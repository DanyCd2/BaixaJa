# Servidor BaixaJá (Render)

Este servidor roda o `yt-dlp` e o `FFmpeg` na nuvem para tirar o peso da análise e da conversão do seu Redmi A5.

## Como subir no Render (grátis)

1. Envie esta pasta `backend/` para o seu repositório no GitHub (pelo botão do GitHub no AI Studio).
2. Acesse [render.com](https://render.com) e crie/entre na sua conta.
3. Clique em **New +** → **Web Service** e escolha o seu repositório.
4. Configure:
   - **Root Directory:** `backend`
   - **Runtime:** `Docker`
   - **Instance Type:** `Free`
   - **Health Check Path:** `/health`
5. *(Opcional)* Em **Environment Variables**:
   - `API_KEY`: defina uma senha curta se quiser que só o seu app use o servidor.
   - `YOUTUBE_COOKIES_B64`: apenas se quiser adicionar cookies do YouTube em base64 como último recurso.
6. Clique em **Create Web Service** e aguarde terminar (uns 2–4 min).
7. Copie a URL gerada (ex.: `https://baixaja-server.onrender.com`).

## Como ativar no app BaixaJá

1. Abra o **BaixaJá** → **Mais** → **Ajustes**.
2. Em **Servidor externo (Render)**, ative a chave.
3. Cole a URL do Render (e a `API_KEY`, se você criou uma).
4. Toque em **Testar conexão**.

> **Nota do plano gratuito do Render:** se o servidor ficar 15 minutos sem uso, ele dorme e leva uns 20–40 segundos para acordar na primeira análise do dia. Depois disso, as análises ficam super rápidas!
>
> **Importante:** o servidor mantém todas as funcionalidades do app e salva os vídeos com o **título original**. Se o servidor estiver desligado, basta desativar a chave em Ajustes para voltar a usar o motor interno do celular.
