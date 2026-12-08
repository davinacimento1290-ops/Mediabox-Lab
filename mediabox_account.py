import hashlib
import hmac
import secrets
import sqlite3
import time
from urllib.parse import urlparse

import requests
from flask import request, session, redirect, url_for, render_template_string, jsonify


PAGE = """<!doctype html>
<html lang="pt-BR">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="dark">
<title>{{ title }} • MEDIABOX</title>
<style>
*{box-sizing:border-box}body{margin:0;min-height:100vh;padding:20px;display:grid;place-items:center;background:radial-gradient(ellipse at 10% 0%,#29214b 0,transparent 36%),radial-gradient(ellipse at 100% 10%,#183d50 0,transparent 34%),#070a12;color:#f5f7ff;font-family:Inter,system-ui,Arial}
main{width:min(440px,100%);padding:26px;border:1px solid #34405b;border-radius:24px;background:linear-gradient(150deg,#141b2d,#0a101d);box-shadow:0 28px 90px #0008}
.brand{font-size:12px;letter-spacing:3px;color:#b7a5ff;font-weight:900}.mark{width:54px;height:54px;display:grid;place-items:center;margin:20px 0 14px;border-radius:17px;background:linear-gradient(140deg,#a78bfa,#67e8f9);color:#101322;font-size:26px;font-weight:950}
h1{font-size:28px;margin:0 0 7px}p{color:#9eabc2;line-height:1.55;font-size:13px}
label{display:block;margin:15px 0 6px;color:#cbd5e8;font-size:12px;font-weight:750}
input{width:100%;padding:14px;border:1px solid #34435f;border-radius:12px;background:#080e19;color:#fff;font:inherit;outline:none}
input:focus{border-color:#9d8bff;box-shadow:0 0 0 3px #9d8bff22}
button{width:100%;margin-top:18px;padding:14px;border:0;border-radius:12px;background:linear-gradient(100deg,#9d8bff,#70e6e0);color:#0a1020;font-weight:900;font-size:14px;cursor:pointer}
a{color:#9fe8f0;text-decoration:none}.switch{margin-top:18px;text-align:center}.error{padding:11px;border:1px solid #9f4e64;border-radius:10px;background:#5c26351c;color:#ffb4c3}.note{font-size:11px;color:#7f8da6;margin-top:17px}
</style></head>
<body><main>
<div class="brand">MEDIABOX · ACCOUNT CENTER</div><div class="mark">M</div>
<h1>{{ title }}</h1><p>{{ description }}</p>
{% if error %}<div class="error">{{ error }}</div>{% endif %}
<form method="post" action="{{ action }}">
<input type="hidden" name="csrf_token" value="{{ csrf }}">
<input type="hidden" name="next" value="{{ next_url }}">
<label for="email">E-MAIL</label>
<input id="email" name="email" type="email" maxlength="320" autocomplete="email" placeholder="voce@email.com" required>
<label for="password">SENHA</label>
<input id="password" name="password" type="password" minlength="{{ min_password }}" maxlength="128" autocomplete="{{ autocomplete }}" placeholder="Sua senha" required>
{% if register %}<label for="confirm">CONFIRMAR SENHA</label><input id="confirm" name="confirm" type="password" minlength="10" maxlength="128" autocomplete="new-password" placeholder="Digite novamente" required>{% endif %}
<button type="submit">{{ button }}</button>
</form>
<div class="switch">{% if register %}Já tem conta? <a href="{{ login_url }}">Entrar</a>{% else %}Ainda não tem conta? <a href="{{ register_url }}">Criar conta</a>{% endif %}</div>
<div class="note">Autenticação central protegida pelo API HUB. Sua senha não é armazenada neste aplicativo.</div>
</main></body></html>"""


class MediaboxAccountAuth:
    def __init__(self, app, db_path, logger):
        self.app = app
        self.db_path = db_path
        self.logger = logger
        self.base_url = (app.config.get("API_HUB_BASE_URL") or "").strip()
        if not self.base_url:
            import os
            self.base_url = os.environ.get("API_HUB_BASE_URL", "https://api-hub-lwnq.onrender.com")
        self.base_url = self.base_url.rstrip("/")
        self._init_db()
        self._register_routes()

    def _connect(self):
        con = sqlite3.connect(self.db_path, timeout=15)
        con.row_factory = sqlite3.Row
        return con

    def _init_db(self):
        with self._connect() as con:
            con.execute("""
                CREATE TABLE IF NOT EXISTS mediabox_account_sessions (
                    session_hash TEXT PRIMARY KEY,
                    api_token TEXT NOT NULL,
                    user_id INTEGER NOT NULL,
                    email TEXT NOT NULL,
                    expires_at REAL NOT NULL,
                    validated_at REAL NOT NULL
                )
            """)
            con.execute("CREATE INDEX IF NOT EXISTS idx_mediabox_account_expiry ON mediabox_account_sessions(expires_at)")

    def _api(self, path, payload=None, token=None):
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        try:
            response = requests.request(
                "POST" if payload is not None else "GET",
                self.base_url + path,
                json=payload,
                headers=headers,
                timeout=(5, 18),
            )
            try:
                data = response.json()
            except ValueError:
                data = {}
            if response.status_code >= 400:
                detail = data.get("detail") or data.get("message") or "O serviço de contas recusou a solicitação."
                if isinstance(detail, dict):
                    detail = detail.get("message") or "Não foi possível autenticar."
                return None, str(detail)[:240], response.status_code
            return data, "", response.status_code
        except requests.Timeout:
            return None, "O API HUB demorou para responder. Tente novamente.", 504
        except requests.RequestException:
            self.logger.exception("Falha de comunicação com API HUB durante autenticação.")
            return None, "Não foi possível conectar ao serviço de contas agora.", 502

    @staticmethod
    def _safe_next(value):
        value = (value or "/").strip()
        parsed = urlparse(value)
        if not value.startswith("/") or value.startswith("//") or parsed.netloc:
            return "/"
        return value

    @staticmethod
    def _csrf_ok(value):
        expected = session.get("mediabox_account_csrf", "")
        return bool(expected and value and hmac.compare_digest(expected, value))

    def _render(self, register=False, error="", next_url="/"):
        csrf = session.setdefault("mediabox_account_csrf", secrets.token_urlsafe(32))
        return render_template_string(
            PAGE,
            title="Criar conta" if register else "Entrar na sua conta",
            description=("Crie sua conta MEDIABOX. Use um e-mail válido e uma senha com pelo menos 10 caracteres."
                         if register else "Entre para acessar o MEDIABOX. Sua conta é validada pelo API HUB central."),
            error=error,
            csrf=csrf,
            action="/cadastro" if register else "/login",
            next_url=self._safe_next(next_url),
            min_password=10 if register else 1,
            autocomplete="new-password" if register else "current-password",
            register=register,
            button="CRIAR CONTA" if register else "ENTRAR",
            login_url="/login",
            register_url="/cadastro",
        )

    def _store_session(self, data):
        token = str(data.get("access_token") or "")
        user = data.get("user") or {}
        if not token.startswith("mbx_") or not user.get("id") or not user.get("email"):
            raise ValueError("Resposta de autenticação inválida do API HUB.")
        session_id = secrets.token_urlsafe(40)
        session_hash = hashlib.sha256(session_id.encode("utf-8")).hexdigest()
        expires_at = time.time() + max(60, int(data.get("expires_in", 0)))
        with self._connect() as con:
            con.execute(
                """INSERT INTO mediabox_account_sessions
                   (session_hash,api_token,user_id,email,expires_at,validated_at)
                   VALUES(?,?,?,?,?,?)""",
                (session_hash, token, int(user["id"]), str(user["email"]), expires_at, time.time()),
            )
        session.pop("mediabox_account_session", None)
        session.pop("mediabox_autenticado", None)
        session.pop("mediabox_usuario", None)
        session.pop("mediabox_account_csrf", None)
        session.permanent = True
        session["mediabox_account_session"] = session_id
        session["mediabox_autenticado"] = True
        session["mediabox_usuario"] = str(user["email"])
        session["mediabox_account_csrf"] = secrets.token_urlsafe(32)

    def _session_row(self):
        session_id = session.get("mediabox_account_session")
        if not session_id:
            return None
        session_hash = hashlib.sha256(session_id.encode("utf-8")).hexdigest()
        with self._connect() as con:
            row = con.execute(
                "SELECT * FROM mediabox_account_sessions WHERE session_hash=? AND expires_at>?",
                (session_hash, time.time()),
            ).fetchone()
        return row

    def is_authenticated(self):
        row = self._session_row()
        if row is None:
            session.pop("mediabox_autenticado", None)
            session.pop("mediabox_usuario", None)
            return False
        if time.time() - float(row["validated_at"]) > 300:
            data, error, status_code = self._api("/v1/auth/me", token=row["api_token"])
            if data is None:
                if status_code == 401:
                    with self._connect() as con:
                        con.execute(
                            "DELETE FROM mediabox_account_sessions WHERE session_hash=?",
                            (row["session_hash"],),
                        )
                    session.pop("mediabox_account_session", None)
                    session.pop("mediabox_autenticado", None)
                    session.pop("mediabox_usuario", None)
                    return False
                # Keep a recently verified session usable during a brief API HUB outage.
                if time.time() - float(row["validated_at"]) > 6 * 60 * 60:
                    return False
            else:
                with self._connect() as con:
                    con.execute(
                        "UPDATE mediabox_account_sessions SET validated_at=? WHERE session_hash=?",
                        (time.time(), row["session_hash"]),
                    )
                session["mediabox_usuario"] = data.get("email", row["email"])
        session["mediabox_autenticado"] = True
        session["mediabox_usuario"] = row["email"]
        return True

    def api_token(self):
        row = self._session_row()
        return row["api_token"] if row else None

    def _register_routes(self):
        @self.app.after_request
        def add_account_controls(response):
            if (
                response.mimetype != "text/html"
                or request.path.startswith("/admin")
                or not session.get("mediabox_autenticado")
            ):
                return response
            csrf = session.get("mediabox_account_csrf", "")
            email = session.get("mediabox_usuario", "Conta MEDIABOX")
            safe_email = str(email).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")[:120]
            control = (
                '<div style="position:fixed;z-index:99990;top:10px;right:10px;display:flex;'
                'align-items:center;gap:8px;padding:7px 10px;border:1px solid #52617b;'
                'border-radius:12px;background:#0b1220ee;color:#e8efff;font:12px system-ui">'
                '<span>' + safe_email + '</span>'
                '<form method="post" action="/logout" style="margin:0">'
                '<input type="hidden" name="csrf_token" value="' + csrf + '">'
                '<button style="padding:7px 9px;margin:0;border:0;border-radius:8px;'
                'background:#27334b;color:#fff;font-weight:800">Sair</button></form></div>'
            )
            try:
                body = response.get_data(as_text=True)
                if "</body>" in body:
                    response.set_data(body.replace("</body>", control + "</body>", 1))
                    response.headers.pop("Content-Length", None)
            except (RuntimeError, UnicodeDecodeError):
                self.logger.warning("Não foi possível inserir o controle de conta na página.")
            return response

        @self.app.get("/login")
        def mediabox_login():
            if self.is_authenticated():
                return redirect(self._safe_next(request.args.get("next")))
            return self._render(next_url=request.args.get("next", "/"))

        @self.app.post("/login")
        def mediabox_login_submit():
            if not self._csrf_ok(request.form.get("csrf_token")):
                return self._render(error="Sessão do formulário expirada. Atualize a página e tente novamente.")
            data, error, _ = self._api("/v1/auth/login", {
                "email": request.form.get("email", ""),
                "password": request.form.get("password", ""),
            })
            if data is None:
                return self._render(error=error, next_url=request.form.get("next", "/"))
            try:
                self._store_session(data)
            except (ValueError, TypeError, KeyError):
                self.logger.exception("Resposta inválida do login central.")
                return self._render(error="O serviço de contas retornou uma resposta inválida.")
            return redirect(self._safe_next(request.form.get("next")))

        @self.app.get("/cadastro")
        def mediabox_register():
            return self._render(register=True, next_url=request.args.get("next", "/"))

        @self.app.post("/cadastro")
        def mediabox_register_submit():
            if not self._csrf_ok(request.form.get("csrf_token")):
                return self._render(register=True, error="Sessão do formulário expirada. Atualize a página e tente novamente.")
            password = request.form.get("password", "")
            if password != request.form.get("confirm", ""):
                return self._render(register=True, error="As senhas não correspondem.", next_url=request.form.get("next", "/"))
            data, error, _ = self._api("/v1/auth/register", {
                "email": request.form.get("email", ""),
                "password": password,
            })
            if data is None:
                return self._render(register=True, error=error, next_url=request.form.get("next", "/"))
            try:
                self._store_session(data)
            except (ValueError, TypeError, KeyError):
                self.logger.exception("Resposta inválida do cadastro central.")
                return self._render(register=True, error="O serviço de contas retornou uma resposta inválida.")
            return redirect(self._safe_next(request.form.get("next")))

        @self.app.post("/logout")
        def mediabox_logout():
            if not self._csrf_ok(request.form.get("csrf_token")):
                return jsonify({"erro": "Solicitação inválida."}), 400
            row = self._session_row()
            if row:
                self._api("/v1/auth/logout", payload={}, token=row["api_token"])
                with self._connect() as con:
                    con.execute(
                        "DELETE FROM mediabox_account_sessions WHERE session_hash=?",
                        (row["session_hash"],),
                    )
            session.clear()
            return redirect(url_for("mediabox_login"))


def register_account_auth(app, db_path, logger):
    return MediaboxAccountAuth(app, db_path, logger)
