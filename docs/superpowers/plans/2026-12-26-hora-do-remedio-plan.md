# Hora do Remédio Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the native Android app **Hora do Remédio** (Patient Mode, Caregiver Mode, isolated Local/Demo Mode), its free Supabase + Firebase FCM HTTP v1 backend, Portuguese setup guide, automated TDD tests, and compiled debug APK.

**Architecture:** Offline-first Android app (Kotlin + Jetpack Compose, Room, `AlarmManager.setAlarmClock()`, `OkHttp` + `kotlinx.serialization` Supabase client with single-flight Auth refresh and Realtime Phoenix WebSocket) paired with a zero-cost Supabase Free Tier backend (`pg_cron` server-side dose evaluation + `push_outbox` + Deno FCM HTTP v1 Edge Function).

**Tech Stack:** AGP `8.6.1`, Kotlin `2.0.21`, KSP `2.0.21-1.0.28`, Compose BOM `2024.12.01`, Room `2.6.1`, WorkManager `2.10.0`, DataStore `1.1.1`, OkHttp `4.12.0`, kotlinx.serialization `1.7.3`, Coil `2.7.0`, ZXing `3.5.3`, CameraX `1.4.1`, MLKit Barcode `17.3.0`, Firebase BOM `33.7.0`, JUnit `4.13.2`, Robolectric `4.14.1`, MockWebServer `4.12.0`.

**Spec:** `docs/superpowers/specs/2026-12-26-hora-do-remedio-design.md`

## Global Constraints
- Package ID: `com.horadoremedio.app`, App Name: `Hora do Remédio`, `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`, JVM 17.
- Maven repos ONLY `google()` and `https://maven-central.storage-download.googleapis.com/maven2/` (never bare `mavenCentral()` or `gradlePluginPortal()`).
- Apply `google-services` plugin conditionally only when `app/google-services.json` exists.
- Separate Room databases: `hora_do_remedio.db` (cloud) and `demo_meds.db` (local/demo).
- Clinical day window: `05:00 → 04:59` (`00:00` and `00:05` at end of day).
- Default delay tolerance: `15 min`; default snooze: `5 min` (configurable `5/10/15`, max `3x`); ring cycle: `2 min on / 3 min off`, ceiling `12 cycles`.

## Review Focus
1. Close-spaced alarm collision (`06:00` overdue/snoozed + `06:05` due now) preserving both groups inside `ActiveAlarmQueue` without overwriting.
2. Elderly hand tremor during hold-to-confirm (`~1.5s`) allowing finger drift inside button bounds while ignoring accidental short taps.
3. Offline Patient `TAKEN` vs remote Caregiver override/undo/Hospital Pause reconciliation (no duplicates, remote `TAKEN` dismisses active alarm).
4. Kotlin ↔ SQL schedule parity for `INTERVAL_HOURS` (fixed planned times, 48h across midnight), `WEEKLY_DAYS`, `endDate`, `America/Sao_Paulo`, and `05:00–04:59` clinical day.
5. Grouped delay alert fan-in (1 push for multiple meds at same time) and PRN double-dose guard (`Última vez tomado: hoje às HH:mm`).

## Tasks
- [ ] **Task 1:** Repo init, Superpowers docs, Gradle skeleton, conditional `google-services`, Manifest, resources.
- [ ] **Task 2:** Domain models, `ScheduleCalculator`, `DoseConflictResolver`, `InitialMotherRoutinePreset` (TDD).
- [ ] **Task 3:** Room DBs (`hora_do_remedio.db` & `demo_meds.db`), `PinHasher`, `SettingsStore`, `EncryptedTokenStore`, `LocalPhotoStore` (TDD).
- [ ] **Task 4:** Android 14/15 alarm engine (`AlarmScheduler`, `AlarmAudioTtsController`, `AlarmForegroundService`, `AlarmReceiver`, `BootReceiver`, `HoldToConfirmButton`, `AlarmActivity`) (TDD).
- [ ] **Task 5:** Supabase OkHttp/Realtime client, single-flight Auth, `MedicationRepository`, `SyncWorker`, guarded FCM (TDD).
- [ ] **Task 6:** Accessible Jetpack Compose UI (Onboarding, Patient Mode, Caregiver Mode 4 tabs, Calendar, Medication Editor, QR Pairing, Hospital Pause, TTS toggle, Settings).
- [ ] **Task 7:** Supabase Free Tier SQL migration (`001_initial_schema.sql`), `send-push` Deno Edge Function, `GUIA_CONFIGURACAO.md`.
- [ ] **Task 8:** Full unit tests, Android Lint, `assembleDebug` APK verification, independent code review & fixes.
