# MEDIABOX — Video Hub

Repositório público de desenvolvimento do MEDIABOX.

## Estrutura
- `main.py`: aplicação web Flask.
- `mediabox_captcha.py`: verificação anti-bot.
- `admin_control.py`: painel de administração.
- `app/`: projeto Android nativo.
- `.github/workflows/build.yml`: automação de compilação Android.

## Configuração segura
Não publique nem adicione senhas, tokens, cookies, chaves de API ou arquivos de sessão.
Configure credenciais e chaves somente nas variáveis privadas do serviço de hospedagem.

Variáveis usadas pelo projeto incluem:
- `MEDIABOX_HOSTED=true`
- `MEDIABOX_USERNAME`
- `MEDIABOX_PASSWORD_HASH`
- `MEDIABOX_SECRET_KEY`
- `YOUTUBE_API_KEY`

**Atenção:** antes de implantar uma cópia pública, configure as variáveis privadas e revise as permissões e os arquivos versionados. O modo local legado possui credenciais padrão de desenvolvimento; não o utilize em um servidor público sem configurar as variáveis de autenticação.

## Build Android
O workflow em `.github/workflows/build.yml` compila o APK de depuração por GitHub Actions.

## MEDIABOX Terminal PRO

A interface do Terminal PRO fica em `/terminal` e inclui:
- Editor de arquivos Python com salvamento no workspace.
- Execução remota via serviço separado `terminal-runner`.
- Saída padrão, erros, histórico básico de execuções e cancelamento.
- Gerenciador de dependências por projeto (PIP instala os pacotes no sandbox de cada execução).
- Gerenciador de arquivos com limite de 100 arquivos e 512 KB por arquivo.
- Workspace anônimo separado por sessão do navegador, com token CSRF nas operações de escrita.

### Variáveis da API MEDIABOX

Configure no serviço Flask:
- `TERMINAL_DATABASE_URL`: PostgreSQL dedicado do Terminal PRO. Se omitido, o código usa SQLite local apenas como contingência; em Railway sem volume, esse modo não é durável.
- `MEDIABOX_SECRET_KEY`: chave estável de sessão Flask para preservar os cookies assinados entre reinicializações.
- Para o bucket S3 Railway: `AWS_ENDPOINT_URL`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_S3_BUCKET_NAME` e `AWS_DEFAULT_REGION`.
- `MEDIABOX_TERMINAL_RUNNER_URL`: URL pública HTTPS do serviço Runner, sem barra final.
- `TERMINAL_RUNNER_SECRET`: segredo aleatório compartilhado entre API e Runner.

### Variáveis do Runner

Configure no serviço `mediabox-terminal-runner`:
- Root Directory: `/terminal-runner`
- Build Command: `npm install`
- Start Command: `npm start`
- `TERMINAL_RUNNER_SECRET`: o mesmo segredo privado configurado na API.

O Runner usa Railway Sandboxes; a disponibilidade do recurso precisa estar habilitada no workspace Railway. O sandbox é descartável, sem acesso à rede privada do projeto, com limite de CPU/memória, 90 s de execução, 120 s para PIP e até três execuções simultâneas por instância.

### Observações operacionais

- O serviço web principal não executa código enviado por usuários.
- O Runner exige autenticação de serviço e valida os nomes dos pacotes.
- O modo SQLite local serve somente para desenvolvimento/contingência. Para persistência entre deploys, conecte PostgreSQL.
- A URL `/terminal` só libera execução depois que as variáveis do Runner e do PostgreSQL estiverem configuradas.
- Ainda é necessário configurar os recursos no Railway e validar a execução real no ambiente de staging antes de produção.
