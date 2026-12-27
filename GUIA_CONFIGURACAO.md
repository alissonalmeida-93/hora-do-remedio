# Guia de Configuração — Hora do Remédio

Este guia mostra passo a passo (em português e **100% gratuito, sem cartão de crédito**) como testar o aplicativo agora mesmo no celular e depois ativar o acompanhamento remoto entre o celular da paciente e os celulares dos cuidadores.

---

## Parte 1 — Testar agora mesmo (Modo Local / Demonstração)

Você **não precisa** criar nenhuma conta para testar alarmes, voz falada, fotos, telas e a rotina completa dos 14 medicamentos:

1. Transfira e instale o arquivo APK compilado no celular Android:
   - `app/build/outputs/apk/debug/app-debug.apk`
   - Se o Android pedir permissão para instalar de fontes desconhecidas, autorize apenas para o gerenciador de arquivos / WhatsApp.
2. Na primeira abertura, toque em **Modo Local / Demonstração**.
3. O aplicativo já carrega automaticamente os **14 medicamentos / 23 horários / 29 doses diárias** da lista enviada (das `06:00` às `00:05`, no ciclo `05:00–04:59`).
4. Toque em **Alarme 5s** para ver e ouvir o despertador em tela cheia:
   - Teste segurar o botão verde **TOMEI (segure 1,5s)**.
   - Teste **Adiar 5 min** e **Não vou tomar / Pular**.
   - Toque no ícone de **Engrenagem** para ligar/desligar a **voz falada (TTS)** e testar o **Modo Hospital / Pausar Tudo**.
   - Toque em **Cuidador** para ver a **Folhinha do Dia**, o **Calendário** e o cadastro de medicamentos.

---

## Parte 2 — Criar o backend gratuito no Supabase (sem cartão)

1. Acesse [https://supabase.com](https://supabase.com) e crie uma conta gratuita (**New Project** → plano Free).
2. Anote em **Project Settings → API**:
   - **Project URL** (`https://xxxxx.supabase.co`)
   - **anon public key**
3. **Ative login anônimo (sem CAPTCHA):**
   - Vá em **Authentication → Providers → Anonymous Sign-Ins** e ative (**Save**).
   - Deixe CAPTCHA desativado (o aplicativo não tem tela de login para a idosa).
4. **Execute o script do banco:**
   - Vá em **SQL Editor → New Query**.
   - Cole todo o conteúdo de `supabase/migrations/001_initial_schema.sql` e clique em **Run**.
   - Confirme que não houve erro e que as tabelas apareceram em **Table Editor**.

---

## Parte 3 — Ativar notificações push gratuitas (Firebase Spark, sem cartão)

1. Acesse [https://console.firebase.google.com](https://console.firebase.google.com) e crie um projeto gratuito (plano **Spark** — **não** ative Blaze!).
2. Adicione um app Android com o pacote exato: **`com.horadoremedio.app`**.
3. Baixe o arquivo **`google-services.json`** e salve em:
   - `hora-do-remedio/app/google-services.json`
4. Em **Configurações do Projeto → Contas de serviço**, clique em **Gerar nova chave privada** (baixe o arquivo JSON da Service Account — **nunca** suba esse arquivo para o GitHub!).

---

## Parte 4 — Publicar a função de envio de alertas (`send-push`)

1. Escolha uma senha longa aleatória para proteger o webhook (ex.: `openssl rand -hex 24`).
2. No painel do Supabase, vá em **Project Settings → Vault → Secrets** e crie dois segredos:
   - `send_push_url` = `https://<SEU-PROJETO>.supabase.co/functions/v1/send-push`
   - `push_webhook_secret` = *(a senha aleatória gerada)*
3. Instale o CLI do Supabase (ou publique pelo painel **Edge Functions**):
   ```bash
   supabase login
   supabase link --project-ref <SEU-PROJECT-REF>
   supabase secrets set PUSH_WEBHOOK_SECRET="<MESMA-SENHA-ALEATORIA>"
   supabase secrets set FIREBASE_SERVICE_ACCOUNT_JSON="$(cat firebase-service-account.json)"
   supabase functions deploy send-push --no-verify-jwt
   ```

---

## Parte 5 — Compilar e conectar o APK na nuvem

1. Você pode informar a URL e a Anon Key de duas formas:
   - **Pelo próprio aplicativo:** na tela inicial toque em **Configurar nuvem Supabase (opcional)** e cole a URL + Anon Key; **ou**
   - **Embutido no APK:** adicione em `local.properties`:
     ```properties
     SUPABASE_URL=https://<SEU-PROJETO>.supabase.co
     SUPABASE_ANON_KEY=<SUA-ANON-KEY>
     ```
2. Com `app/google-services.json` no lugar, recompile o APK:
   ```bash
   gradle :app:assembleDebug
   ```
   O Gradle detecta o `google-services.json` automaticamente e habilita o Firebase FCM!
3. No **celular da paciente**: escolha **Celular do Paciente**, defina um PIN de 4 dígitos, conclua o checklist de permissões e gere o código de 6 dígitos / QR Code.
4. No **celular de cada cuidador** (você pode conectar quantos cuidadores quiser para monitorar o mesmo paciente): escolha **Celular do Cuidador**, permita notificações e escaneie o QR Code (ou digite o código de 6 dígitos).
   - Em **Ajustes**, é possível **editar o nome do paciente e o nome de cada cuidador**, **trocar ou remover a foto** dos remédios em **Remédios**, e ativar **Silenciar alertas neste celular** para o cuidador que quiser ver tudo apenas ao abrir o app (sem afetar os alertas dos outros cuidadores).
5. Na aba **Remédios** do cuidador, toque em **Carregar rotina inicial (14 remédios)** se quiser já iniciar com todos os 14 medicamentos cadastrados!

---

## Parte 6 — Checklist crítico no celular Android da paciente

Para o despertador tocar **sempre** — inclusive com a tela bloqueada, no silencioso e após dias parado:

1. **Notificações:** Permitido.
2. **Alarmes exatos:** Permitido (*Configurações → Apps → Hora do Remédio → Alarmes e lembretes*).
3. **Exibir em tela cheia no bloqueio:** Permitido.
4. **Bateria — Sem restrições / Não otimizar:**
   - **Samsung:** *Configurações → Apps → Hora do Remédio → Bateria → Não restrito*. Também desative em *Assistência do aparelho → Bateria → Limites de uso em segundo plano → Nunca suspender*.
   - **Xiaomi / Redmi / POCO:** *Bateria → Sem restrições* + ative **Início automático (Autostart)** e **Mostrar na tela de bloqueio / Pop-ups em segundo plano**.
   - **Motorola:** *Configurações → Apps → Hora do Remédio → Bateria → Sem restrições*.
5. **Voz em Português (TTS):** *Configurações → Idioma e entrada → Conversão de texto em voz → Instalar dados de voz → Português (Brasil)*.
6. **Volume de Alarme:** confira se o volume de **Alarme** não está zerado (o app também eleva automaticamente para um mínimo seguro durante o toque e restaura ao encerrar).

---

## Observação sobre inatividade no Supabase Free Tier
Projetos gratuitos do Supabase podem pausar após 7 dias **sem chamadas externas via API**. Com o uso diário normal (o celular da paciente envia `heartbeat` a cada alarme e a cada 30 min), o projeto se mantém ativo automaticamente. Se o celular ficar desligado por mais de uma semana seguida, basta reativar o projeto no painel do Supabase com 1 clique.

---

## Parte 7 — Atualizações automáticas dentro do app (GitHub Releases, 100% gratuito)

O aplicativo agora inclui um **verificador e instalador de atualizações interno** conectado às Releases públicas do repositório `alissonalmeida-93/hora-do-remedio`:

1. **Instalação única da versão assinada (`v1.1.0+`):**
   - Baixe o APK oficial da última Release em [https://github.com/alissonalmeida-93/hora-do-remedio/releases/latest](https://github.com/alissonalmeida-93/hora-do-remedio/releases/latest).
   - Todos os APKs publicados pelo GitHub Actions usam a **mesma chave de assinatura fixa** (salva em segredos criptografados do repositório). Assim, toda atualização futura instala **por cima**, preservando todos os remédios, fotos e histórico.
2. **Como atualizar nos celulares depois:**
   - **Celular do Cuidador:** aparece um aviso no topo quando sai versão nova, ou você pode ir em **Ajustes → Atualizações do aplicativo → Verificar atualizações**.
   - **Celular do Paciente:** o aviso não atrapalha a tela principal da idosa; o cuidador abre **cadeado (PIN) → Atualizações do aplicativo**.
   - O app baixa o APK com verificação **HTTPS + SHA-256**. Na primeira vez, o Android pede para autorizar **"Instalar apps desconhecidos"** para o Hora do Remédio; depois é só confirmar **"Atualizar"**.
3. **Secrets opcionais para builds futuros no GitHub Actions:**
   - Quando configurar o Firebase e o Supabase, você pode salvar (em *Settings → Secrets and variables → Actions*):
     - `SUPABASE_URL` e `SUPABASE_ANON_KEY`
     - `GOOGLE_SERVICES_JSON_BASE64` (conteúdo de `app/google-services.json` codificado em Base64)
   - Assim, todas as novas versões compiladas pelo GitHub Actions já sairão com nuvem e notificações push embutidas!

