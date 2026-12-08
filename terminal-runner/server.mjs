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
let activeRuns = 0;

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
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw Object.assign(new Error("JSON inválido."), { status: 400 });
  }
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
  return { code: body.code, packages: [...new Set(packages)] };
}

async function executePython({ code, packages }) {
  let sandbox;
  let stdout = "";
  let stderr = "";
  const append = (current, chunk) => (current + String(chunk)).slice(-48_000);

  try {
    sandbox = await Sandbox.create({
      networkIsolation: "ISOLATED",
      idleTimeoutMinutes: 1
    });

    await sandbox.exec("mkdir -p /workspace/packages", { timeoutSec: 10 });
    await sandbox.files.write("/workspace/main.py", code);
    await sandbox.files.write(
      "/workspace/runner.py",
      "import runpy, sys\nsys.path.insert(0, '/workspace/packages')\nrunpy.run_path('/workspace/main.py', run_name='__main__')\n"
    );

    if (packages.length) {
      const install = await sandbox.exec(
        "python3 -m pip install --disable-pip-version-check --no-input --target /workspace/packages " +
          packages.map((name) => "'" + name + "'").join(" "),
        {
          timeoutSec: INSTALL_TIMEOUT_SEC,
          onStdout: (chunk) => { stdout = append(stdout, chunk); },
          onStderr: (chunk) => { stderr = append(stderr, chunk); }
        }
      );
      if (install.exitCode !== 0) {
        return {
          ok: false, phase: "pip", exitCode: install.exitCode,
          stdout: append(stdout, install.stdout), stderr: append(stderr, install.stderr),
          timedOut: Boolean(install.timedOut)
        };
      }
    }

    const result = await sandbox.exec("python3 -I /workspace/runner.py", {
      timeoutSec: EXEC_TIMEOUT_SEC,
      onStdout: (chunk) => { stdout = append(stdout, chunk); },
      onStderr: (chunk) => { stderr = append(stderr, chunk); }
    });
    return {
      ok: result.exitCode === 0 && !result.timedOut,
      phase: "execute", exitCode: result.exitCode,
      stdout: append(stdout, result.stdout), stderr: append(stderr, result.stderr),
      timedOut: Boolean(result.timedOut), truncated: Boolean(result.truncated)
    };
  } finally {
    if (sandbox) await sandbox.destroy().catch(() => {});
  }
}

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    return send(res, 200, { status: "ok", service: "mediabox-terminal-runner", activeRuns, capacity: MAX_CONCURRENT_RUNS });
  }
  if (req.method !== "POST" || req.url !== "/v1/run") return send(res, 404, { error: "Rota não encontrada." });
  if (!authorized(req)) return send(res, 401, { error: "Não autorizado." });
  if (activeRuns >= MAX_CONCURRENT_RUNS) return send(res, 429, { error: "Limite de execuções simultâneas atingido. Tente novamente." });

  activeRuns += 1;
  const runId = crypto.randomUUID();
  try {
    const body = validateInput(await readJson(req));
    const result = await executePython(body);
    return send(res, result.ok ? 200 : 422, { runId, ...result });
  } catch (error) {
    return send(res, error.status || 500, {
      runId,
      error: error.status ? error.message : "Falha ao preparar o ambiente Python."
    });
  } finally {
    activeRuns = Math.max(0, activeRuns - 1);
  }
});

server.requestTimeout = 150_000;
server.headersTimeout = 10_000;
server.listen(PORT, "0.0.0.0", () => {
  console.log("MEDIABOX Terminal Runner listening on " + PORT);
  if (!RUNNER_SECRET) console.error("TERMINAL_RUNNER_SECRET is not configured; run endpoint is locked.");
});
