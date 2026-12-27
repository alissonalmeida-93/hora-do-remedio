# Hora do Remédio — Especificação de Design (Aprovada)

**Data:** 2026-12-26  
**Plataforma:** Android Nativo (Kotlin + Jetpack Compose, Material 3, `minSdk = 26`, `targetSdk = 35`)  
**Pacote:** `com.horadoremedio.app`

## 1. Intenção e Escopo
Aplicativo familiar **Hora do Remédio** para ajudar **1 paciente idosa** a tomar uma rotina complexa e próxima (ex.: 14 medicamentos, 23 horários diários, 29 doses entre `06:00` e `00:05`, incluindo pares separados por apenas 5 minutos como `06:00 → 06:05`), acompanhada por **1 ou mais familiares/cuidadores** no mesmo aplicativo Android (em **Modo Cuidador**), sem custos mensais e sem cartão de crédito.

### Dentro da v1
- Aplicativo único Android (APK instalável diretamente) com 3 modos:
  1. **Celular do Paciente** (acessibilidade: letras `20–32sp`, alto contraste, alvos `>= 56dp`, proteção por PIN de 4 dígitos).
  2. **Celular do Cuidador** (tempo real, alertas push de atraso/pulo/PRN, edição remota de remédios, confirmação/correção manual, Modo Hospital, controle de voz falada, histórico em calendário).
  3. **Modo Local / Demonstração** (banco Room isolado `demo_meds.db`, botão *"Testar alarme em 5s"*, alternância `Paciente ↔ Cuidador` no mesmo celular e botão *"Carregar rotina inicial (14 remédios)"*).
- **Ciclo do Dia Clínico `05:00 → 04:59`:** `00:00` e `00:05` aparecem no fim da rotina do mesmo dia (`06:00 – 00:05`, com selo *Madrugada*), mantendo armazenamento canônico em data civil + hora local + UTC.
- **Voz Falada (TTS `pt-BR`) configurável (ON/OFF)** pelo cuidador ou pelo paciente (atrás de PIN).
- **Modo Hospital / Pausar Tudo** (motivo opcional + data/hora opcional de retomada automática).
- **Dose alternativa / texto flexível** (ex.: `40 gotas ou 1 comprimido`).
- **Soneca padrão de 5 minutos** (`5`, `10` ou `15 min` configuráveis), até 3 vezes por horário.
- **Botão opcional "Carregar rotina inicial (14 remédios)"** com os dados reais da imagem enviada.

### Fora da v1
- iOS / Web, múltiplos pacientes, controle de estoque de comprimidos, exportação em PDF.

## 2. Abordagens Arquiteturais Escolhidas
1. **Detecção de atrasos na nuvem:** avaliação das regras de agenda diretamente no PostgreSQL via `pg_cron` (1 min) usando `families.timezone` e chave natural única `(medication_id, scheduled_local_date, scheduled_local_time)`. Só chama Edge Function `send-push` quando há linhas em `push_outbox`.
2. **Motor de alarmes Android 14/15:** fila reativa no Room (`ActiveAlarmQueue`) + agendamento apenas do próximo horário único (mais soneca/retocada) via `AlarmManager.setAlarmClock()`. Evita colisões em horários de 5 min (`06:00` vs `06:05`) e respeita limites de FGS no Android 14/15.
3. **Transporte Supabase:** cliente leve `OkHttp` + `kotlinx.serialization` + WebSocket Realtime Phoenix v1 com `Mutex` single-flight para renovação de JWT anônimo (evita revogação por reuso de refresh token e conflitos Ktor/Kotlin).

## 3. Resoluções do Builder Check (Segurança, Confiabilidade e Clínica)
- **Foreground Service (`mediaPlayback`) + re-ring seguro:** `AlarmForegroundService` toca por 2 min em `USAGE_ALARM`, encerra o serviço e agenda nova retocada 3 min depois via `setAlarmClock()`, com teto de **12 ciclos (~60 min)**. Em tela desbloqueada, posta notificação `CATEGORY_ALARM` com `setDeleteIntent` (reaparece se deslizada), botão `ABRIR ALARME` e roteamento automático ao abrir o app.
- **Heartbeat `T+0` contra falsos alertas offline:** ao acordar no `AlarmForegroundService`, envia `heartbeat()` imediatamente; `pg_cron` marca o celular como offline apenas se `patient.last_seen_at < scheduled_at_utc - 5 min`.
- **TTS em `USAGE_ALARM`:** sequenciado com o toque (toque → pausa → fala → pausa → toque), volume mínimo seguro restaurado ao parar, bloqueio de `KEYCODE_VOLUME_DOWN` durante toque ativo e checagem de voz `pt-BR` no onboarding.
- **Conflitos offline e histórico imutável:** soft-delete (`archived_at`) + snapshot de nome/dosagem em `dose_logs`. Confirmação `TAKEN` do paciente nunca é sobrescrita por `PENDING`. `TAKEN`/`SKIPPED` remoto do cuidador cancela imediatamente o alarme ativo/adiado no celular do paciente (risco de dose dupla).
- **Segurança & LGPD:** códigos de 6 dígitos com TTL de 15 min + rate limit (5 falhas / 15 min por `auth.uid()`), QR token de alta entropia, helper `public.get_my_family_ids()` (`SECURITY DEFINER STABLE`) sem recursão de RLS, fotos em bucket privado salvas localmente em `filesDir/med_photos/`.
- **Recuperação de vida real:** re-vincular celular do paciente via código gerado pelo cuidador (índice único `one_patient_per_family`), reset remoto de PIN, revogação de cuidadores conectados, `POST_NOTIFICATIONS` no onboarding do cuidador.
- **FCM + `config_version`:** push de edição remota exibe notificação discreta (`"Lista de remédios atualizada pelo cuidador"`) para evitar rebaixamento pelo Android e dispara `SyncWorker` expedito; painel do cuidador mostra `"Sincronizado"` vs `"Aguardando celular do paciente"`.
- **Build sem chaves de nuvem:** plugin `google-services` aplicado condicionalmente apenas se `app/google-services.json` existir; Supabase URL/anon key injetados via `local.properties` com fallback vazio.

## 4. Rotina Inicial (14 Medicamentos / 23 Horários / 29 Doses)
1. Dipirona (`1 comprimido`): `06:00, 12:00, 18:00, 00:00`
2. Tramadol (`1 comprimido`): `06:00, 12:00, 18:00, 00:00`
3. Simeticona (`40 gotas ou 1 comprimido`): `06:05, 12:05, 18:05, 00:05`
4. Omeprazol (`2 cápsulas`): `06:15`
5. Metronidazol (`2 comprimidos`): `07:00, 15:00, 23:00`
6. Cilostazol (`1 comprimido`): `07:05, 19:00`
7. Lactulose (`10 ml`): `07:15, 15:15, 23:15`
8. Bromoprida (`1 comprimido`): `07:30`
9. Ciprofloxacino (`1 comprimido`): `08:00, 20:00`
10. Hidroclorotiazida (`1 comprimido`): `09:00`
11. AAS (`1 comprimido`): `13:00`
12. Diosmina (`1 comprimido`): `13:00`
13. Xafac (`1 comprimido`): `19:00`
14. Trezete (`1 comprimido`): `21:00`
