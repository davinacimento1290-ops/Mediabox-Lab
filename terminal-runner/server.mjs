import http from "node:http";
import crypto from "node:crypto";
import { Sandbox } from "railway";

const PORT = Number(process.env.PORT || 8080);
const RUNNER_SECRET = process.env.TERMINAL_RUNNER_SECRET || "";
const MAX_BODY_BYTES = 96 * 1024;
const MAX_CODE_BYTES = 64 * 1024;
const MAX_PACKAGES = 12;
const EXEC_TIMEOUT_SEC = 90;
const INSTALL_TIMEOUT_SEC = 120;
const MAX_CONCURRENT_RUNS = 3;
const JOB_TTL_MS = 60 * 60 * 1000;
const jobs = new Map();

const pythonTemplate = Sandbox.template().withPackages("python3", "python3-pip");
const appendOutput = (current, chunk) => (current + String(chunk)).slice(-48000);

function send(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": Buffer.byteLength(body),
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
    "referrer-policy": "no-referrer"
  });
  res.end(body);
}

function authorized(req) {
  if (!RUNNER_SECRET) return false;
  const header = req.headers.authorization || "";
  const supplied = header.startsWith("Bearer ") ? header.slice(7) : "";
  const a = Buffer.from(supplied);
  const b = Buffer.from(RUNNER_SECRET);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

async function readJson(req) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw Object.assign(new Error("Corpo da requisição muito grande."), { status: 413 });
    chunks.push(chunk);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString("utf8")); }
  catch { throw Object.assign(new Error("JSON inválido."), { status: 400 }); }
}

function validateInput(body) {
  if (!body || typeof body.code !== "string" || !body.code.trim()) {
    throw Object.assign(new Error("Envie o código Python no campo code."), { status: 400 });
  }
  if (Buffer.byteLength(body.code, "utf8") > MAX_CODE_BYTES) {
    throw Object.assign(new Error("O código ultrapassa o limite de 64 KB."), { status: 413 });
  }
  const packages = body.packages ?? [];
  if (!Array.isArray(packages) || packages.length > MAX_PACKAGES) {
    throw Object.assign(new Error("Informe no máximo 12 pacotes por execução."), { status: 400 });
  }
  for (const name of packages) {
    if (typeof name !== "string" || !/^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/.test(name)) {
      throw Object.assign(new Error("Nome de pacote inválido."), { status: 400 });
    }
  }
  const jobId = typeof body.jobId === "string" && /^[a-f0-9-]{16,64}$/i.test(body.jobId)
    ? body.jobId : crypto.randomUUID();
  return { jobId, code: body.code, packages: [...new Set(packages)] };
}

async function executeJob(job, code, packages) {
  let sandbox;
  try {
    const sandboxOptions = {
      networkIsolation: "ISOLATED",
      idleTimeoutMinutes: 1,
      resources: { cpu: 1, memoryGB: 1 }
    };

    // Prefer the cached Python image. If Railway cannot build its template,
    // fall back to the standard Ubuntu sandbox and prepare Python at runtime.
    try {
      sandbox = await Sandbox.create(pythonTemplate, sandboxOptions);
    } catch (templateError) {
      const templateId = templateError?.templateId ? ` (${templateError.templateId})` : "";
      job.stderr = appendOutput(
        job.stderr,
        `[template] ${templateError?.name || "Error"}${templateId}: ${templateError?.message || String(templateError)}\\n`
      );
      job.phase = "prepare";
      sandbox = await Sandbox.create(sandboxOptions);
      job.sandbox = sandbox;

      const prepare = sandbox.exec(
        "set -e; if ! command -v python3 >/dev/null 2>&1; then apt-get update && apt-get install -y python3 python3-pip; elif ! python3 -m pip --version >/dev/null 2>&1; then apt-get update && apt-get install -y python3-pip; fi; python3 --version; python3 -m pip --version",
        {
          timeoutSec: 180,
          ephemeral: true,
          maxOutputBytes: 24000,
          onStdout: chunk => { job.stdout = appendOutput(job.stdout, chunk); },
          onStderr: chunk => { job.stderr = appendOutput(job.stderr, chunk); }
        }
      );
      job.execHandle = prepare;
      const prepared = await prepare;
      job.execHandle = null;
      if (prepared.exitCode !== 0 || prepared.timedOut) {
        throw new Error(
          prepared.timedOut
            ? "Tempo limite ao preparar Python no ambiente Ubuntu."
            : "A imagem padrão não conseguiu disponibilizar Python e PIP: " + (prepared.stderr || "erro sem detalhes")
        );
      }
    }
    job.sandbox = sandbox;
    if (job.cancelled) throw new Error("Execução cancelada.");

    await sandbox.exec("mkdir -p /workspace/packages", { timeoutSec: 10, ephemeral: true });
    await sandbox.files.write("/workspace/main.py", code);
    await sandbox.files.write(
      "/workspace/runner.py",
      "import runpy, sys\nsys.path.insert(0, '/workspace/packages')\nrunpy.run_path('/workspace/main.py', run_name='__main__')\n"
    );

    if (packages.length) {
      job.phase = "pip";
      const installHandle = sandbox.exec(
        "python3 -m pip install --disable-pip-version-check --no-input --target /workspace/packages " +
          packages.map((name) => "'" + name + "'").join(" "),
        { timeoutSec: INSTALL_TIMEOUT_SEC, ephemeral: true, maxOutputBytes: 48000,
          onStdout: chunk => { job.stdout = appendOutput(job.stdout, chunk); },
          onStderr: chunk => { job.stderr = appendOutput(job.stderr, chunk); } }
      );
      job.execHandle = installHandle;
      const install = await installHandle;
      job.execHandle = null;
      if (job.cancelled) throw new Error("Execução cancelada.");
      if (install.exitCode !== 0 || install.timedOut) {
        job.exitCode = install.exitCode;
        job.status = install.timedOut ? "failed" : "failed";
        job.error = install.timedOut ? "Tempo limite da instalação PIP excedido." : "Falha ao instalar dependências.";
        return;
      }
    }

    if (job.cancelled) throw new Error("Execução cancelada.");
    job.phase = "execute";
    const runHandle = sandbox.exec("python3 -I /workspace/runner.py", {
      timeoutSec: EXEC_TIMEOUT_SEC,
      ephemeral: true,
      maxOutputBytes: 48000,
      onStdout: chunk => { job.stdout = appendOutput(job.stdout, chunk); },
      onStderr: chunk => { job.stderr = appendOutput(job.stderr, chunk); }
    });
    job.execHandle = runHandle;
    const result = await runHandle;
    job.execHandle = null;
    job.exitCode = result.exitCode;
    job.truncated = Boolean(result.truncated);
    if (job.cancelled) {
      job.status = "cancelled";
      return;
    }
    job.status = result.exitCode === 0 && !result.timedOut ? "succeeded" : "failed";
    if (result.timedOut) job.error = "Tempo limite de execução de 90 segundos excedido.";
  } catch (error) {
    if (job.cancelled) {
      job.status = "cancelled";
      job.error = "Execução interrompida.";
    } else {
      job.status = "failed";
      job.error = "Falha ao preparar ou executar o ambiente Python.";
      job.stderr = (job.stderr + "\n" + String(error?.message || error)).slice(-48000);
    }
  } finally {
    if (sandbox) await sandbox.destroy().catch(() => {});
    job.sandbox = null;
    job.finishedAt = Date.now();
    if (job.status === "running") job.status = job.cancelled ? "cancelled" : "failed";
  }
}

function cleanJobs() {
  const now = Date.now();
  for (const [id, job] of jobs) {
    if (job.finishedAt && now - job.finishedAt > JOB_TTL_MS) jobs.delete(id);
  }
}

function publicJob(job) {
  return {
    jobId: job.id, status: job.status, phase: job.phase,
    stdout: job.stdout, stderr: job.stderr, exitCode: job.exitCode,
    error: job.error, truncated: Boolean(job.truncated),
    createdAt: new Date(job.createdAt).toISOString(),
    finishedAt: job.finishedAt ? new Date(job.finishedAt).toISOString() : null
  };
}

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    return send(res, 200, {
      status: "ok", service: "mediabox-terminal-runner",
      activeRuns: [...jobs.values()].filter(j => ["queued", "running"].includes(j.status)).length,
      capacity: MAX_CONCURRENT_RUNS
    });
  }
  if (!authorized(req)) return send(res, 401, { error: "Não autorizado." });

  if (req.method === "POST" && req.url === "/v1/jobs") {
    try {
      cleanJobs();
      const input = validateInput(await readJson(req));
      if (jobs.has(input.jobId)) return send(res, 409, { error: "ID de execução já utilizado." });
      const active = [...jobs.values()].filter(j => ["queued", "running"].includes(j.status)).length;
      if (active >= MAX_CONCURRENT_RUNS) return send(res, 429, { error: "Limite de execuções simultâneas atingido." });
      const job = {
        id: input.jobId, status: "queued", phase: "queued", stdout: "", stderr: "",
        exitCode: null, error: "", truncated: false, cancelled: false,
        sandbox: null, execHandle: null, createdAt: Date.now(), finishedAt: null
      };
      jobs.set(job.id, job);
      setImmediate(() => {
        if (job.cancelled) { job.status = "cancelled"; job.finishedAt = Date.now(); return; }
        job.status = "running";
        executeJob(job, input.code, input.packages).catch(() => {});
      });
      return send(res, 202, publicJob(job));
    } catch (error) {
      return send(res, error.status || 500, { error: error.status ? error.message : "Falha ao criar execução." });
    }
  }

  const match = req.url.match(/^\/v1\/jobs\/([a-f0-9-]{16,64})(?:\/(stop))?$/i);
  if (!match) return send(res, 404, { error: "Rota não encontrada." });
  const job = jobs.get(match[1]);
  if (!job) return send(res, 404, { error: "Execução não encontrada ou expirada." });

  if (req.method === "GET" && !match[2]) return send(res, 200, publicJob(job));
  if (req.method === "POST" && match[2] === "stop") {
    if (["succeeded", "failed", "cancelled"].includes(job.status)) return send(res, 409, { error: "A execução já terminou." });
    job.cancelled = true;
    job.status = "cancelled";
    job.error = "Execução interrompida pelo usuário.";
    job.finishedAt = Date.now();
    if (job.execHandle) await job.execHandle.kill().catch(() => {});
    if (job.sandbox) await job.sandbox.destroy().catch(() => {});
    return send(res, 200, publicJob(job));
  }
  return send(res, 405, { error: "Método não permitido." });
});

server.requestTimeout = 150_000;
server.headersTimeout = 10_000;
server.listen(PORT, "0.0.0.0", () => {
  console.log("MEDIABOX Terminal Runner listening on " + PORT);
  if (!RUNNER_SECRET) console.error("TERMINAL_RUNNER_SECRET is not configured; run endpoint is locked.");
});
