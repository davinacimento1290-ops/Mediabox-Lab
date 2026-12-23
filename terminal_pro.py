"""MEDIABOX Terminal PRO: workspaces, files, dependencies and isolated Python jobs."""
import json
import logging
import os
import re
import secrets
import threading
import time
import uuid
from datetime import datetime, timezone

import requests
from flask import jsonify, render_template_string, request, session

try:
    from sqlalchemy import create_engine, text
except ImportError:  # Fail closed: the feature reports unavailable instead of silently losing data.
    create_engine = None
    text = None

log = logging.getLogger("MEDIABOX.TERMINAL")
MAX_FILE_BYTES = 512 * 1024
MAX_FILES = 100
MAX_PACKAGES = 12
MAX_CODE_BYTES = 64 * 1024
PACKAGE_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")
PATH_RE = re.compile(r"^[A-Za-z0-9 _./-]{1,180}$")
HTML = r"""<!doctype html>
<html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#09080f"><title>MEDIABOX Terminal PRO</title>
<style>
:root{color-scheme:dark;--bg:#09080f;--panel:#12111b;--panel2:#191725;--line:#2c293a;--muted:#9c98ad;--text:#f5f2ff;--purple:#a78bfa;--purple2:#7c3aed;--green:#69e6ad;--red:#ff7189}
*{box-sizing:border-box}body{margin:0;background:radial-gradient(900px 500px at 90% -15%,#34205b55,transparent 60%),var(--bg);color:var(--text);font:14px Inter,system-ui,Segoe UI,sans-serif;min-height:100vh}
.top{height:68px;border-bottom:1px solid var(--line);display:flex;align-items:center;justify-content:space-between;padding:0 22px;background:#0b0a12eF;position:sticky;top:0;z-index:4;backdrop-filter:blur(14px)}
.brand{display:flex;align-items:center;gap:12px;font-weight:800;letter-spacing:.08em}.mark{width:34px;height:34px;border:1.5px solid var(--purple);border-radius:11px;display:grid;place-items:center;color:#d7c5ff;font-size:19px;box-shadow:0 0 24px #8b5cf633}.brand small{display:block;color:var(--muted);font-size:10px;letter-spacing:.16em;margin-top:2px}
.status{color:var(--muted);font-size:12px;display:flex;align-items:center;gap:8px}.dot{width:8px;height:8px;background:var(--green);border-radius:50%;box-shadow:0 0 12px #69e6ad88}
.wrap{max-width:1440px;margin:auto;padding:22px}.heading{display:flex;justify-content:space-between;align-items:end;gap:14px;margin-bottom:18px}.heading h1{font-size:25px;margin:0 0 5px}.heading p{margin:0;color:var(--muted)}
.tabs{display:flex;gap:7px;padding:6px;background:var(--panel);border:1px solid var(--line);border-radius:14px;width:max-content;max-width:100%;overflow:auto;margin-bottom:16px}
.tab{border:0;background:transparent;color:var(--muted);padding:10px 15px;border-radius:10px;font-weight:650;cursor:pointer;white-space:nowrap}.tab.active{background:#33254f;color:#e8dcff;box-shadow:inset 0 0 0 1px #7251a8}
.layout{display:grid;grid-template-columns:minmax(220px,260px) minmax(0,1fr);gap:14px}.panel{background:linear-gradient(160deg,#171522,#111019);border:1px solid var(--line);border-radius:16px;overflow:hidden;min-width:0}.panel-head{padding:14px 16px;border-bottom:1px solid var(--line);display:flex;align-items:center;justify-content:space-between;font-weight:700}.panel-body{padding:14px}
.files{display:flex;flex-direction:column;gap:5px;max-height:540px;overflow:auto}.file{border:1px solid transparent;background:transparent;color:#d9d5e6;text-align:left;padding:10px;border-radius:9px;cursor:pointer;display:flex;justify-content:space-between;gap:8px}.file:hover,.file.selected{background:#29233a;border-color:#45365f}.file span:last-child{color:var(--muted);font-size:11px}
.btn{border:1px solid #51416c;background:#2c2141;color:#f2eaff;border-radius:10px;padding:9px 12px;font-weight:650;cursor:pointer}.btn.primary{background:linear-gradient(135deg,#8958d6,#6336aa);border-color:#9a73dc}.btn.ghost{background:#171521;border-color:var(--line);color:#c9c4d6}.btn.danger{background:#3a1b2a;border-color:#713149;color:#ffb7c5}.btn:disabled{opacity:.45;cursor:not-allowed}
.actions{display:flex;gap:8px;flex-wrap:wrap}.editorbar{display:flex;justify-content:space-between;gap:10px;align-items:center;padding:10px 12px;border-bottom:1px solid var(--line);flex-wrap:wrap}.filename{font-weight:700;color:#e4dcf4}.editor{width:100%;min-height:480px;resize:vertical;border:0;outline:0;background:#0d0c14;color:#e8e3f2;padding:18px;font:13px/1.65 ui-monospace,SFMono-Regular,Consolas,monospace;tab-size:4;white-space:pre;overflow:auto}
.output{background:#09090e;border:1px solid #252230;border-radius:12px;padding:14px;min-height:140px;max-height:330px;overflow:auto;color:#d4d0df;font:12px/1.6 ui-monospace,monospace;white-space:pre-wrap;overflow-wrap:anywhere}.output .err{color:#ff9cae}.subtabs{display:flex;gap:8px;margin-bottom:12px;align-items:center;flex-wrap:wrap}.field{background:#0d0c14;border:1px solid #373246;color:var(--text);padding:11px 12px;border-radius:10px;min-width:0;width:100%;outline:none}.field:focus,.editor:focus{border-color:#9165d2}.muted{color:var(--muted)}.notice{padding:11px 13px;background:#201b2c;border:1px solid #413354;border-radius:10px;color:#cfc5e2;margin:10px 0}.grid2{display:grid;grid-template-columns:1fr 1fr;gap:12px}.package{display:flex;align-items:center;justify-content:space-between;padding:11px 12px;border:1px solid var(--line);border-radius:10px;margin-top:8px}.empty{color:var(--muted);padding:24px;text-align:center}.hidden{display:none!important}.foot{color:#777286;font-size:11px;text-align:center;padding:18px}.pill{font-size:10px;padding:4px 8px;border-radius:99px;background:#29233a;color:#c9b4f4}.runline{display:flex;justify-content:space-between;align-items:center;margin:12px 0 8px}
@media(max-width:760px){.wrap{padding:14px}.top{padding:0 14px}.heading{align-items:start;flex-direction:column}.layout{grid-template-columns:1fr}.files{max-height:180px}.editor{min-height:360px}.tabs{width:100%}.tab{flex:1;padding:10px 11px}.grid2{grid-template-columns:1fr}}
</style></head><body>
<header class="top"><div class="brand"><div class="mark">M</div><div>MEDIABOX <small>TERMINAL PRO</small></div></div><div class="status"><i class="dot"></i><span id="connection">Conectando ao workspace</span></div></header>
<main class="wrap"><div class="heading"><div><h1>Seu ambiente Python</h1><p>Edite arquivos, gerencie dependências e execute código em ambiente isolado.</p></div><a href="/" class="btn ghost" style="text-decoration:none">← Voltar ao MEDIABOX</a></div>
<nav class="tabs" aria-label="Seções"><button class="tab active" data-tab="editor">⌘ Editor</button><button class="tab" data-tab="terminal">▣ Terminal</button><button class="tab" data-tab="pip">⬡ PIP</button><button class="tab" data-tab="files">▤ Arquivos</button></nav>
<section id="view-editor" class="view"><div class="layout"><aside class="panel"><div class="panel-head"><span>Projeto</span><button class="btn ghost" id="newFile">＋ Novo</button></div><div class="panel-body"><div class="files" id="fileList"><div class="empty">Carregando arquivos…</div></div><div class="notice" id="storageNotice">Workspace individual.</div></div></aside><div class="panel"><div class="editorbar"><span class="filename" id="activeName">main.py</span><div class="actions"><button class="btn ghost" id="saveFile">Salvar</button><button class="btn primary" id="runCode">▶ Executar</button></div></div><textarea class="editor" id="code" spellcheck="false" autocapitalize="off" autocomplete="off" aria-label="Código Python"></textarea><div class="panel-body"><div class="runline"><b>Saída da última execução</b><span class="pill" id="runStatus">PRONTO</span></div><pre class="output" id="editorOutput">Execute seu código para ver a saída aqui.</pre></div></div></div></section>
<section id="view-terminal" class="view hidden"><div class="panel"><div class="panel-head"><span>Terminal de execução</span><span class="pill" id="terminalState">IDLE</span></div><div class="panel-body"><div class="notice">O código roda em um sandbox Linux separado. O terminal mostra stdout, stderr e o resultado do processo.</div><div class="actions" style="margin-bottom:12px"><button class="btn primary" id="terminalRun">▶ Executar main.py</button><button class="btn danger" id="stopRun" disabled>■ Parar execução</button><button class="btn ghost" id="clearOutput">Limpar saída</button></div><pre class="output" id="terminalOutput">Aguardando execução…</pre><div class="muted" id="jobMeta" style="margin-top:10px"></div><div style="margin-top:20px"><b>Execuções recentes</b><div id="runHistory" class="files" style="margin-top:10px"><div class="empty">Nenhuma execução registrada.</div></div></div></div></div></section>
<section id="view-pip" class="view hidden"><div class="panel"><div class="panel-head"><span>Gerenciador de pacotes PIP</span><span class="pill">DEPENDÊNCIAS DO PROJETO</span></div><div class="panel-body"><p class="muted">Adicione pacotes pelo nome. Eles serão instalados no sandbox isolado durante cada execução; não são instalados no servidor principal.</p><div class="actions"><input class="field" id="packageName" placeholder="Ex.: requests" style="max-width:420px"><button class="btn primary" id="addPackage">Adicionar pacote</button></div><div id="packageList" style="margin-top:16px"><div class="empty">Nenhuma dependência configurada.</div></div><div class="notice">Limite de 12 dependências por projeto. A instalação ocorre dentro do ambiente temporário de execução.</div></div></div></section>
<section id="view-files" class="view hidden"><div class="panel"><div class="panel-head"><span>Gerenciador de arquivos</span><div class="actions"><button class="btn ghost" id="refreshFiles">Atualizar</button><button class="btn primary" id="createTextFile">＋ Criar arquivo</button></div></div><div class="panel-body"><div class="notice">Arquivos do workspace são separados por navegador. Tamanho máximo por arquivo: 512 KB.</div><div id="fileManager" class="files"><div class="empty">Carregando…</div></div></div></div></section>
<div class="foot">MEDIABOX TERMINAL PRO · Execução isolada · Nunca execute código desconhecido em contas ou dados sensíveis.</div></main>
<script>
const $=id=>document.getElementById(id);let csrf="",files=[],active="main.py",packages=[],currentJob=null,pollTimer=null;
const api=async(path,opts={})=>{const headers={"Content-Type":"application/json",...(opts.headers||{})};if(opts.method&&opts.method!=="GET")headers["X-CSRF-Token"]=csrf;const r=await fetch(path,{credentials:"same-origin",...opts,headers});let d={};try{d=await r.json()}catch{}if(!r.ok)throw new Error(d.error||d.erro||("HTTP "+r.status));return d};
function setTab(name){document.querySelectorAll(".tab").forEach(b=>b.classList.toggle("active",b.dataset.tab===name));document.querySelectorAll(".view").forEach(v=>v.classList.toggle("hidden",v.id!=="view-"+name))}
document.querySelectorAll(".tab").forEach(b=>b.addEventListener("click",()=>setTab(b.dataset.tab)));
function safeText(v){return String(v??"")}
function renderFiles(){const html=files.map(f=>'<button class="file '+(f.path===active?'selected':'')+'" data-file="'+encodeURIComponent(f.path)+'"><span>▤ '+safeText(f.path)+'</span><span>'+Math.ceil(f.size/1024)+' KB</span></button>').join("")||'<div class="empty">Nenhum arquivo ainda.</div>'; $("fileList").innerHTML=html;$("fileManager").innerHTML=files.map(f=>'<div class="package"><span>▤ '+safeText(f.path)+' <small class="muted">· '+f.size+' bytes</small></span><div class="actions"><button class="btn ghost" data-open="'+encodeURIComponent(f.path)+'">Abrir</button><button class="btn danger" data-delete="'+encodeURIComponent(f.path)+'">Excluir</button></div></div>').join("")||'<div class="empty">Nenhum arquivo ainda.</div>';document.querySelectorAll("[data-file],[data-open]").forEach(b=>b.addEventListener("click",()=>openFile(decodeURIComponent(b.dataset.file||b.dataset.open))));document.querySelectorAll("[data-delete]").forEach(b=>b.addEventListener("click",()=>deleteFile(decodeURIComponent(b.dataset.delete))))}
async function refreshFiles(){const d=await api("/api/terminal/files");files=d.files||[];renderFiles()}
async function openFile(path){try{const d=await api("/api/terminal/files?path="+encodeURIComponent(path));active=path;$("activeName").textContent=path;$("code").value=d.content||"";renderFiles();setTab("editor")}catch(e){alert(e.message)}}
async function saveFile(){const content=$("code").value;if(new Blob([content]).size>524288)throw new Error("Arquivo maior que 512 KB.");await api("/api/terminal/files",{method:"POST",body:JSON.stringify({action:"save",path:active,content})});await refreshFiles();$("runStatus").textContent="SALVO"}
$("saveFile").addEventListener("click",async()=>{try{await saveFile()}catch(e){alert(e.message)}});
async function createFile(){const name=prompt("Nome do arquivo (ex.: main.py):","novo.py");if(!name)return;await api("/api/terminal/files",{method:"POST",body:JSON.stringify({action:"save",path:name,content:""})});await refreshFiles();await openFile(name)}
$("newFile").addEventListener("click",()=>createFile().catch(e=>alert(e.message)));$("createTextFile").addEventListener("click",()=>createFile().catch(e=>alert(e.message)));$("refreshFiles").addEventListener("click",()=>refreshFiles().catch(e=>alert(e.message)));
async function deleteFile(path){if(!confirm("Excluir "+path+"?"))return;await api("/api/terminal/files",{method:"POST",body:JSON.stringify({action:"delete",path})});if(active===path){active="main.py";$("activeName").textContent=active;$("code").value=""}await refreshFiles()}
function renderPackages(){$("packageList").innerHTML=packages.map(p=>'<div class="package"><span>⬡ '+safeText(p)+'</span><button class="btn danger" data-remove="'+encodeURIComponent(p)+'">Remover</button></div>').join("")||'<div class="empty">Nenhuma dependência configurada.</div>';document.querySelectorAll("[data-remove]").forEach(b=>b.addEventListener("click",()=>changePackage("remove",decodeURIComponent(b.dataset.remove))))}
async function changePackage(action,name){await api("/api/terminal/packages",{method:"POST",body:JSON.stringify({action,name})});const d=await api("/api/terminal/packages");packages=d.packages||[];renderPackages()}
$("addPackage").addEventListener("click",async()=>{try{const n=$("packageName").value.trim();await changePackage("add",n);$("packageName").value=""}catch(e){alert(e.message)}});
async function refreshHistory(){try{const d=await api("/api/terminal/jobs");const items=d.jobs||[];$("runHistory").innerHTML=items.map(j=>'<button class="file" data-history="'+encodeURIComponent(j.id)+'"><span>▶ '+safeText(j.id.slice(0,10))+' · '+safeText(j.status)+'</span><span>'+safeText(j.created_at||"")+'</span></button>').join("")||'<div class="empty">Nenhuma execução registrada.</div>';document.querySelectorAll("[data-history]").forEach(b=>b.addEventListener("click",()=>loadHistory(decodeURIComponent(b.dataset.history))))}catch(e){$("runHistory").textContent=e.message}}
async function loadHistory(id){try{const d=await api("/api/terminal/jobs/"+encodeURIComponent(id));currentJob=null;$("terminalState").textContent=(d.status||"").toUpperCase();$("terminalOutput").textContent=(d.stdout||"")+(d.stderr?"\n[stderr]\n"+d.stderr:"")+(d.error?"\n[erro]\n"+d.error:"")||"Sem saída."; $("jobMeta").textContent="Execução "+id+" · código: "+(d.exit_code??"—");$("stopRun").disabled=true;setTab("terminal")}catch(e){alert(e.message)}}
async function run(){try{await saveFile();$("runStatus").textContent="ENVIANDO";$("terminalState").textContent="QUEUED";$("editorOutput").textContent="Preparando sandbox…";$("terminalOutput").textContent="Preparando sandbox…";$("stopRun").disabled=false;$("runCode").disabled=true;$("terminalRun").disabled=true;const d=await api("/api/terminal/run",{method:"POST",body:JSON.stringify({path:active})});currentJob=d.job_id;$("jobMeta").textContent="Execução "+currentJob;await refreshHistory();setTab("terminal");poll()}catch(e){$("editorOutput").textContent=e.message;$("terminalOutput").textContent=e.message;$("runStatus").textContent="ERRO";$("stopRun").disabled=true;$("runCode").disabled=false;$("terminalRun").disabled=false}}
async function poll(){if(!currentJob)return;try{const d=await api("/api/terminal/jobs/"+encodeURIComponent(currentJob));$("terminalState").textContent=(d.status||"").toUpperCase();$("terminalOutput").textContent=(d.stdout||"")+(d.stderr?"\n[stderr]\n"+d.stderr:"")+(d.error?"\n[erro]\n"+d.error:"")||(d.status==="queued"?"Na fila…":"Sem saída.");$("editorOutput").textContent=$("terminalOutput").textContent;$("runStatus").textContent=(d.status||"").toUpperCase();if(["succeeded","failed","cancelled"].includes(d.status)){$("stopRun").disabled=true;$("runCode").disabled=false;$("terminalRun").disabled=false;$("jobMeta").textContent="Finalizado · código de saída: "+(d.exit_code??"—");currentJob=null;return}}catch(e){$("terminalOutput").textContent=e.message}pollTimer=setTimeout(poll,1200)}
async function stopRun(){if(!currentJob)return;try{await api("/api/terminal/jobs/"+encodeURIComponent(currentJob)+"/stop",{method:"POST",body:"{}"});$("terminalState").textContent="CANCELANDO"}catch(e){alert(e.message)}}
$("runCode").addEventListener("click",run);$("terminalRun").addEventListener("click",()=>run());$("stopRun").addEventListener("click",stopRun);$("clearOutput").addEventListener("click",()=>{$("terminalOutput").textContent=""});
(async()=>{try{const d=await api("/api/terminal/bootstrap");csrf=d.csrf;$("connection").textContent="Workspace conectado";$("storageNotice").textContent=d.storage_message||"Workspace individual.";packages=d.packages||[];renderPackages();await refreshHistory();await refreshFiles();if(files.some(f=>f.path==="main.py"))await openFile("main.py");else{await api("/api/terminal/files",{method:"POST",body:JSON.stringify({action:"save",path:"main.py",content:"print('Olá do MEDIABOX Terminal PRO!')\n"})});await refreshFiles();await openFile("main.py")}}catch(e){$("connection").textContent="Indisponível";$("storageNotice").textContent=e.message;$("editorOutput").textContent=e.message}})();
</script></body></html>"""

def register(app):
    """Register the Terminal PRO UI and JSON API on the existing Flask app."""
    database_url = (os.environ.get("TERMINAL_DATABASE_URL") or os.environ.get("DATABASE_URL") or "").strip()
    if database_url.startswith("postgres://"):
        database_url = "postgresql+psycopg://" + database_url[len("postgres://"):]
    elif database_url.startswith("postgresql://"):
        database_url = "postgresql+psycopg://" + database_url[len("postgresql://"):]
    persistent = bool(database_url and not database_url.startswith("sqlite:"))
    if not database_url:
        data_dir = os.environ.get("MEDIABOX_TERMINAL_DATA_DIR") or os.path.join(os.path.dirname(os.path.abspath(__file__)), "instance")
        os.makedirs(data_dir, exist_ok=True)
        database_url = "sqlite:///" + os.path.join(data_dir, "terminal-pro.db")
    engine = None
    if create_engine:
        try:
            engine = create_engine(database_url, pool_pre_ping=True, future=True, connect_args={"check_same_thread": False} if database_url.startswith("sqlite:") else {})
            with engine.begin() as conn:
                conn.execute(text("""CREATE TABLE IF NOT EXISTS mb_terminal_files (
                    workspace_id VARCHAR(80) NOT NULL, path VARCHAR(180) NOT NULL,
                    content TEXT NOT NULL, object_key VARCHAR(400), size INTEGER NOT NULL, updated_at VARCHAR(40) NOT NULL,
                    PRIMARY KEY (workspace_id, path))"""))
                conn.execute(text("""CREATE TABLE IF NOT EXISTS mb_terminal_projects (
                    workspace_id VARCHAR(80) PRIMARY KEY, packages TEXT NOT NULL DEFAULT '[]',
                    created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL)"""))
                conn.execute(text("""CREATE TABLE IF NOT EXISTS mb_terminal_jobs (
                    id VARCHAR(80) PRIMARY KEY, workspace_id VARCHAR(80) NOT NULL,
                    status VARCHAR(20) NOT NULL, stdout TEXT NOT NULL DEFAULT '',
                    stderr TEXT NOT NULL DEFAULT '', exit_code INTEGER,
                    error TEXT NOT NULL DEFAULT '', created_at VARCHAR(40) NOT NULL,
                    updated_at VARCHAR(40) NOT NULL)"""))
                conn.execute(text("CREATE INDEX IF NOT EXISTS ix_mb_terminal_jobs_workspace ON mb_terminal_jobs(workspace_id, created_at)"))
        except Exception:
            log.exception("Terminal PRO database initialization failed")
            engine = None
    s3 = None
    s3_bucket = os.environ.get("AWS_S3_BUCKET_NAME", "").strip()
    if s3_bucket and os.environ.get("AWS_ENDPOINT_URL") and os.environ.get("AWS_ACCESS_KEY_ID") and os.environ.get("AWS_SECRET_ACCESS_KEY"):
        try:
            import boto3
            s3 = boto3.client(
                "s3",
                endpoint_url=os.environ["AWS_ENDPOINT_URL"],
                region_name=os.environ.get("AWS_DEFAULT_REGION", "us-west-2"),
                aws_access_key_id=os.environ["AWS_ACCESS_KEY_ID"],
                aws_secret_access_key=os.environ["AWS_SECRET_ACCESS_KEY"]
            )
        except Exception:
            log.exception("Terminal PRO object storage initialization failed")
            s3 = None
    runner_url = os.environ.get("MEDIABOX_TERMINAL_RUNNER_URL", "").rstrip("/")
    runner_secret = os.environ.get("TERMINAL_RUNNER_SECRET", "")
    job_lock = threading.Lock()
    active_workers = set()

    def now():
        return datetime.now(timezone.utc).isoformat()

    def workspace():
        value = session.get("mb_terminal_workspace")
        if not value:
            value = secrets.token_urlsafe(32)
            session["mb_terminal_workspace"] = value
            session.permanent = True
        return value

    def db():
        if engine is None:
            raise RuntimeError("Banco do Terminal PRO indisponível. Configure TERMINAL_DATABASE_URL no Railway.")
        return engine

    def csrf_ok():
        supplied = request.headers.get("X-CSRF-Token", "")
        expected = session.get("mb_terminal_csrf", "")
        return bool(supplied and expected and secrets.compare_digest(supplied, expected))

    def clean_path(value):
        value = str(value or "").strip().replace("\\", "/")
        if not PATH_RE.fullmatch(value) or value.startswith("/") or any(p in {"", ".", ".."} for p in value.split("/")):
            raise ValueError("Caminho de arquivo inválido.")
        if len(value) > 180 or value.lower().endswith((".exe", ".dll", ".so", ".sh", ".bat")):
            raise ValueError("Extensão ou caminho não permitido.")
        return value

    def get_packages(conn, wid):
        row = conn.execute(text("SELECT packages FROM mb_terminal_projects WHERE workspace_id=:w"), {"w": wid}).fetchone()
        return json.loads(row[0]) if row else []

    def ensure_project(conn, wid):
        stamp = now()
        conn.execute(text("""INSERT INTO mb_terminal_projects(workspace_id,packages,created_at,updated_at)
            VALUES(:w,'[]',:n,:n) ON CONFLICT(workspace_id) DO NOTHING"""), {"w": wid, "n": stamp})

    def file_list(conn, wid):
        rows = conn.execute(text("SELECT path,size,updated_at FROM mb_terminal_files WHERE workspace_id=:w ORDER BY path"), {"w": wid}).fetchall()
        return [{"path": r[0], "size": r[1], "updated_at": r[2]} for r in rows]

    def launch_job(job_id, wid, code, packages):
        def work():
            headers = {"Authorization": "Bearer " + runner_secret}
            try:
                with engine.begin() as conn:
                    conn.execute(text("UPDATE mb_terminal_jobs SET status='running',updated_at=:n WHERE id=:id AND workspace_id=:w"), {"n": now(), "id": job_id, "w": wid})
                response = requests.post(
                    runner_url + "/v1/jobs",
                    json={"jobId": job_id, "code": code, "packages": packages},
                    headers=headers,
                    timeout=(10, 20)
                )
                if response.status_code != 202:
                    raise RuntimeError("Runner recusou a execução: " + str(response.text)[:500])
                while True:
                    poll = requests.get(runner_url + "/v1/jobs/" + job_id, headers=headers, timeout=(8, 15))
                    poll.raise_for_status()
                    payload = poll.json()
                    status = str(payload.get("status") or "running")
                    with engine.begin() as conn:
                        conn.execute(text("""UPDATE mb_terminal_jobs SET status=:s,stdout=:o,stderr=:e,exit_code=:c,error=:err,updated_at=:n
                            WHERE id=:id AND workspace_id=:w"""), {
                            "s": status, "o": str(payload.get("stdout") or "")[-48000:],
                            "e": str(payload.get("stderr") or "")[-48000:],
                            "c": payload.get("exitCode"), "err": str(payload.get("error") or "")[:1000],
                            "n": now(), "id": job_id, "w": wid
                        })
                    if status in {"succeeded", "failed", "cancelled"}:
                        break
                    time.sleep(1.2)
            except Exception as exc:
                log.exception("Terminal job %s failed", job_id)
                with engine.begin() as conn:
                    conn.execute(text("""UPDATE mb_terminal_jobs SET status='failed',error=:e,updated_at=:n
                        WHERE id=:id AND workspace_id=:w"""), {"e": str(exc)[:1000], "n": now(), "id": job_id, "w": wid})
            finally:
                with job_lock:
                    active_workers.discard(job_id)
        with job_lock:
            if len(active_workers) >= 3:
                raise RuntimeError("Limite de 3 execuções simultâneas por instância atingido.")
            active_workers.add(job_id)
        threading.Thread(target=work, name="mb-terminal-" + job_id[:8], daemon=True).start()

    @app.get("/terminal")
    def terminal_pro_page():
        return render_template_string(HTML)

    @app.get("/api/terminal/bootstrap")
    def terminal_pro_bootstrap():
        try:
            wid = workspace()
            csrf = session.get("mb_terminal_csrf") or secrets.token_urlsafe(32)
            session["mb_terminal_csrf"] = csrf
            with db().begin() as conn:
                ensure_project(conn, wid)
                packages = get_packages(conn, wid)
            return jsonify({"ok": True, "csrf": csrf, "packages": packages,
                "storage_message": ("PostgreSQL + bucket S3 persistentes." if persistent and s3 else "PostgreSQL persistente; arquivos no banco." if persistent else "Armazenamento local de contingência; pode ser perdido em novo deploy.")})
        except Exception as exc:
            log.exception("Terminal bootstrap failed")
            return jsonify({"error": str(exc)}), 503

    @app.get("/api/terminal/files")
    def terminal_pro_files_get():
        try:
            wid = workspace()
            with db().begin() as conn:
                if request.args.get("path"):
                    path = clean_path(request.args["path"])
                    row = conn.execute(text("SELECT content,size,object_key FROM mb_terminal_files WHERE workspace_id=:w AND path=:p"), {"w": wid, "p": path}).fetchone()
                    if not row:
                        return jsonify({"error": "Arquivo não encontrado."}), 404
                    content = row[0]
                    if row[2] and s3 and s3_bucket:
                        obj = s3.get_object(Bucket=s3_bucket, Key=row[2])
                        content = obj["Body"].read().decode("utf-8")
                    return jsonify({"path": path, "content": content, "size": row[1]})
                return jsonify({"files": file_list(conn, wid)})
        except ValueError as exc:
            return jsonify({"error": str(exc)}), 400
        except Exception as exc:
            log.exception("Terminal files read failed")
            return jsonify({"error": str(exc)}), 503

    @app.post("/api/terminal/files")
    def terminal_pro_files_post():
        if not csrf_ok():
            return jsonify({"error": "Sessão expirada. Atualize a página."}), 403
        data = request.get_json(silent=True) or {}
        try:
            wid = workspace()
            path = clean_path(data.get("path"))
            action = data.get("action")
            with db().begin() as conn:
                ensure_project(conn, wid)
                if action == "delete":
                    old = conn.execute(text("SELECT object_key FROM mb_terminal_files WHERE workspace_id=:w AND path=:p"), {"w": wid, "p": path}).fetchone()
                    result = conn.execute(text("DELETE FROM mb_terminal_files WHERE workspace_id=:w AND path=:p"), {"w": wid, "p": path})
                    if result.rowcount == 0:
                        return jsonify({"error": "Arquivo não encontrado."}), 404
                    if old and old[0] and s3 and s3_bucket:
                        s3.delete_object(Bucket=s3_bucket, Key=old[0])
                    return jsonify({"ok": True})
                if action != "save":
                    return jsonify({"error": "Ação inválida."}), 400
                content = data.get("content")
                if not isinstance(content, str):
                    return jsonify({"error": "Conteúdo inválido."}), 400
                size = len(content.encode("utf-8"))
                if size > MAX_FILE_BYTES:
                    return jsonify({"error": "O arquivo ultrapassa 512 KB."}), 413
                count = conn.execute(text("SELECT COUNT(*) FROM mb_terminal_files WHERE workspace_id=:w"), {"w": wid}).scalar_one()
                exists = conn.execute(text("SELECT 1 FROM mb_terminal_files WHERE workspace_id=:w AND path=:p"), {"w": wid, "p": path}).fetchone()
                if not exists and count >= MAX_FILES:
                    return jsonify({"error": "Limite de 100 arquivos por workspace."}), 409
                stamp = now()
                object_key = None
                stored_content = content
                if s3 and s3_bucket:
                    object_key = "workspaces/" + wid + "/" + path
                    s3.put_object(Bucket=s3_bucket, Key=object_key, Body=content.encode("utf-8"),
                                  ContentType="text/plain; charset=utf-8")
                    stored_content = ""
                conn.execute(text("""INSERT INTO mb_terminal_files(workspace_id,path,content,object_key,size,updated_at)
                    VALUES(:w,:p,:c,:k,:s,:n) ON CONFLICT(workspace_id,path) DO UPDATE SET
                    content=excluded.content,object_key=excluded.object_key,size=excluded.size,updated_at=excluded.updated_at"""),
                    {"w": wid, "p": path, "c": stored_content, "k": object_key, "s": size, "n": stamp})
                conn.execute(text("UPDATE mb_terminal_projects SET updated_at=:n WHERE workspace_id=:w"), {"n": stamp, "w": wid})
            return jsonify({"ok": True, "path": path, "size": size})
        except ValueError as exc:
            return jsonify({"error": str(exc)}), 400
        except Exception as exc:
            log.exception("Terminal file write failed")
            return jsonify({"error": str(exc)}), 503

    @app.get("/api/terminal/packages")
    def terminal_pro_packages_get():
        try:
            with db().begin() as conn:
                return jsonify({"packages": get_packages(conn, workspace())})
        except Exception as exc:
            return jsonify({"error": str(exc)}), 503

    @app.post("/api/terminal/packages")
    def terminal_pro_packages_post():
        if not csrf_ok():
            return jsonify({"error": "Sessão expirada. Atualize a página."}), 403
        data = request.get_json(silent=True) or {}
        action, name = data.get("action"), str(data.get("name") or "").strip()
        if not PACKAGE_RE.fullmatch(name):
            return jsonify({"error": "Nome de pacote inválido. Use apenas letras, números, ponto, hífen ou sublinhado."}), 400
        try:
            wid = workspace()
            with db().begin() as conn:
                ensure_project(conn, wid)
                packages = get_packages(conn, wid)
                if action == "add":
                    if name.lower() not in {p.lower() for p in packages}:
                        if len(packages) >= MAX_PACKAGES:
                            return jsonify({"error": "Limite de 12 pacotes por projeto."}), 409
                        packages.append(name)
                elif action == "remove":
                    packages = [p for p in packages if p.lower() != name.lower()]
                else:
                    return jsonify({"error": "Ação inválida."}), 400
                conn.execute(text("UPDATE mb_terminal_projects SET packages=:p,updated_at=:n WHERE workspace_id=:w"),
                    {"p": json.dumps(packages), "n": now(), "w": wid})
            return jsonify({"ok": True, "packages": packages})
        except Exception as exc:
            log.exception("Terminal package update failed")
            return jsonify({"error": str(exc)}), 503

    @app.post("/api/terminal/run")
    def terminal_pro_run():
        if not csrf_ok():
            return jsonify({"error": "Sessão expirada. Atualize a página."}), 403
        if not runner_url or not runner_secret:
            return jsonify({"error": "Runner ainda não configurado no Railway."}), 503
        try:
            wid = workspace()
            path = clean_path((request.get_json(silent=True) or {}).get("path", "main.py"))
            with db().begin() as conn:
                row = conn.execute(text("SELECT content,size,object_key FROM mb_terminal_files WHERE workspace_id=:w AND path=:p"), {"w": wid, "p": path}).fetchone()
                if not row:
                    return jsonify({"error": "Salve o arquivo antes de executar."}), 404
                code = row[0] or ""
                if row[2]:
                    if not (s3 and s3_bucket):
                        return jsonify({"error": "O arquivo está no Bucket, mas o armazenamento S3 não está disponível."}), 503
                    obj = s3.get_object(Bucket=s3_bucket, Key=row[2])
                    code = obj["Body"].read().decode("utf-8")
                if not isinstance(code, str) or not code.strip():
                    return jsonify({"error": "O arquivo está vazio. Insira e salve o código Python antes de executar."}), 400
                if len(code.encode("utf-8")) > MAX_CODE_BYTES:
                    return jsonify({"error": "O código ultrapassa 64 KB por execução."}), 413
                packages = get_packages(conn, wid)
                jobs = conn.execute(text("SELECT COUNT(*) FROM mb_terminal_jobs WHERE workspace_id=:w AND status IN ('queued','running')"), {"w": wid}).scalar_one()
                if jobs >= 2:
                    return jsonify({"error": "Este workspace já possui duas execuções em andamento."}), 409
                job_id, stamp = uuid.uuid4().hex, now()
                conn.execute(text("""INSERT INTO mb_terminal_jobs(id,workspace_id,status,created_at,updated_at)
                    VALUES(:id,:w,'queued',:n,:n)"""), {"id": job_id, "w": wid, "n": stamp})
            try:
                launch_job(job_id, wid, code, packages)
            except Exception:
                with db().begin() as conn:
                    conn.execute(text("UPDATE mb_terminal_jobs SET status='failed',error=:e,updated_at=:n WHERE id=:id"),
                        {"e": "Limite de execução atingido.", "n": now(), "id": job_id})
                raise
            return jsonify({"ok": True, "job_id": job_id, "status": "queued"}), 202
        except ValueError as exc:
            return jsonify({"error": str(exc)}), 400
        except Exception as exc:
            log.exception("Terminal run request failed")
            return jsonify({"error": str(exc)}), 503

    @app.get("/api/terminal/jobs")
    def terminal_pro_jobs_list():
        try:
            with db().begin() as conn:
                rows = conn.execute(text("""SELECT id,status,created_at,updated_at,exit_code
                    FROM mb_terminal_jobs WHERE workspace_id=:w ORDER BY created_at DESC LIMIT 20"""),
                    {"w": workspace()}).fetchall()
            return jsonify({"jobs": [{"id": r[0], "status": r[1], "created_at": r[2],
                "updated_at": r[3], "exit_code": r[4]} for r in rows]})
        except Exception as exc:
            return jsonify({"error": str(exc)}), 503

    @app.get("/api/terminal/jobs/<job_id>")
    def terminal_pro_job_get(job_id):
        try:
            with db().begin() as conn:
                row = conn.execute(text("""SELECT status,stdout,stderr,exit_code,error,created_at,updated_at
                    FROM mb_terminal_jobs WHERE id=:id AND workspace_id=:w"""), {"id": job_id, "w": workspace()}).fetchone()
            if not row:
                return jsonify({"error": "Execução não encontrada."}), 404
            return jsonify({"status": row[0], "stdout": row[1], "stderr": row[2], "exit_code": row[3],
                "error": row[4], "created_at": row[5], "updated_at": row[6]})
        except Exception as exc:
            return jsonify({"error": str(exc)}), 503

    @app.post("/api/terminal/jobs/<job_id>/stop")
    def terminal_pro_job_stop(job_id):
        if not csrf_ok():
            return jsonify({"error": "Sessão expirada. Atualize a página."}), 403
        try:
            wid = workspace()
            with db().begin() as conn:
                row = conn.execute(text("SELECT status FROM mb_terminal_jobs WHERE id=:id AND workspace_id=:w"), {"id": job_id, "w": wid}).fetchone()
            if not row:
                return jsonify({"error": "Execução não encontrada."}), 404
            if row[0] in {"succeeded", "failed", "cancelled"}:
                return jsonify({"error": "A execução já terminou."}), 409
            response = requests.post(
                runner_url + "/v1/jobs/" + job_id + "/stop",
                headers={"Authorization": "Bearer " + runner_secret},
                timeout=(8, 15)
            )
            if response.status_code not in (200, 409):
                return jsonify({"error": "O Runner não confirmou o cancelamento."}), 502
            payload = response.json()
            with db().begin() as conn:
                conn.execute(text("""UPDATE mb_terminal_jobs SET status='cancelled',stdout=:o,stderr=:e,
                    error=:err,updated_at=:n WHERE id=:id AND workspace_id=:w"""), {
                    "o": str(payload.get("stdout") or "")[-48000:],
                    "e": str(payload.get("stderr") or "")[-48000:],
                    "err": str(payload.get("error") or "Execução interrompida.")[:1000],
                    "n": now(), "id": job_id, "w": wid
                })
            return jsonify({"ok": True, "status": "cancelled"})
        except Exception as exc:
            log.exception("Terminal cancellation failed")
            return jsonify({"error": str(exc)}), 502
