# MEDIABOX Terminal Runner

Serviço separado de execução Python para o MEDIABOX Terminal PRO.

## Runtime
- Node.js 22+
- `RAILWAY_TOKEN`: token de projeto Railway do ambiente de staging, com acesso à API de Sandboxes.
- Railway TypeScript SDK (pacote npm railway)
- Railway Sandboxes: uma VM Linux isolada por execução

## Endpoints
- GET /health: estado operacional.
- POST /v1/run: executa código Python em sandbox descartável.

A rota de execução exige Authorization: Bearer com o valor de TERMINAL_RUNNER_SECRET.

Exemplo de JSON:
{"code":"print('Olá do MEDIABOX')","packages":["requests"]}

## Variáveis
- TERMINAL_RUNNER_SECRET: segredo compartilhado com a API MEDIABOX.
- PORT: fornecida automaticamente pelo Railway.

## Limites
- O código é executado em VM Railway Sandbox, nunca no processo Flask principal.
- Rede configurada como ISOLATED, sem acesso à rede privada do projeto.
- 64 KB por arquivo, 12 pacotes por execução, 90 s de execução e 120 s de instalação.
- Até 3 execuções simultâneas por instância.
- Sandbox destruído em finally, inclusive em falhas.
- O código e a saída não são gravados em logs permanentes.

## Deploy
Configure Root Directory como /terminal-runner, Build Command como npm install e Start Command como npm start. Adicione TERMINAL_RUNNER_SECRET como variável privada. A API MEDIABOX precisará receber o mesmo segredo e MEDIABOX_TERMINAL_RUNNER_URL.

Este serviço ainda não armazena projetos. A camada de API, PostgreSQL e bucket devem implementar identidade de workspace e persistência antes da liberação do recurso a usuários.
