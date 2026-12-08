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
- `MEDIABOX_SECRET_KEY`
- `MEDIABOX_COOKIE_SECURE=true` (obrigatório em hospedagem HTTPS)
- `API_HUB_BASE_URL=https://api-hub-lwnq.onrender.com`
- `API_HUB_ADMIN_TOKEN` (somente para operações administrativas do API HUB; nunca vai ao navegador)
- `MEDIABOX_ADMIN_USERNAME` e `MEDIABOX_ADMIN_PASSWORD_HASH` (painel administrativo legado)
- `YOUTUBE_API_KEY`

## Login central de contas

O acesso às ferramentas do site usa o API HUB como provedor central:
- `/cadastro`: cria uma conta central por e-mail e senha.
- `/login`: autentica a conta no API HUB.
- `/logout`: encerra e revoga a sessão central.
- As rotas de ferramentas exigem uma sessão válida; downloads com link assinado e temporário continuam acessíveis sem login.
- O token Bearer fica no armazenamento privado do servidor Mediabox; o navegador recebe somente um identificador de sessão protegido por cookie HttpOnly.

O API HUB precisa estar implantado com as rotas `/v1/auth/*` antes de ativar esta versão do Mediabox. O painel `/admin` permanece com autenticação administrativa separada.

**Atenção:** antes de implantar uma cópia pública, configure as variáveis privadas e revise as permissões e os arquivos versionados. O modo local legado possui credenciais padrão de desenvolvimento; não o utilize em um servidor público sem configurar as variáveis de autenticação.

## Build Android
O workflow em `.github/workflows/build.yml` compila o APK de depuração por GitHub Actions.
