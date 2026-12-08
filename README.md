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

## MEDIABOX Studio — formatos para redes sociais

O editor fica disponível em `/editor-video` e na página inicial. Perfis incluídos:
- YouTube Shorts, Instagram Reels e TikTok: 9:16, 1080 × 1920.
- Instagram Feed: 4:5, 1080 × 1350; também 1:1, 1080 × 1080.
- YouTube: 16:9, 1920 × 1080.

Modos de enquadramento:
- **Vídeo inteiro (padrão):** preserva o quadro completo, sem cortar; completa o espaço restante com barras pretas.
- **Fundo desfocado:** preserva o vídeo completo em primeiro plano e usa uma cópia ampliada e desfocada como fundo.
- **Preencher:** amplia e recorta para preencher o quadro; é a única opção que corta partes do original.

A prévia usa a mesma proporção e modo de enquadramento selecionados para o FFmpeg. A exportação gera MP4 H.264 + AAC, com opções 480p, 720p e 1080p e acompanhamento de progresso. A versão em desenvolvimento está na branch `feature/mediabox-short-formats`; ela não é publicada automaticamente pelo Railway enquanto o serviço continuar apontando para `feature/mediabox-ai-api-center`.
