-- =============================================================================
-- Hora do Remédio — Schema Inicial, RLS, RPCs, pg_cron & Triggers
-- Supabase Free Tier (100% gratuito, sem cartão de crédito)
-- =============================================================================

-- Extensões necessárias
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS pg_cron;
CREATE EXTENSION IF NOT EXISTS pg_net;

-- =============================================================================
-- 1. TABELAS PRINCIPAIS
-- =============================================================================

CREATE TABLE IF NOT EXISTS public.families (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL DEFAULT 'Família',
    patient_name TEXT NOT NULL DEFAULT 'Mamãe',
    timezone TEXT NOT NULL DEFAULT 'America/Sao_Paulo',
    default_delay_minutes INT NOT NULL DEFAULT 15 CHECK (default_delay_minutes BETWEEN 5 AND 120),
    snooze_minutes INT NOT NULL DEFAULT 5 CHECK (snooze_minutes BETWEEN 5 AND 30),
    tts_enabled BOOLEAN NOT NULL DEFAULT true,
    is_paused BOOLEAN NOT NULL DEFAULT false,
    pause_reason TEXT,
    paused_at_utc TIMESTAMPTZ,
    paused_until_utc TIMESTAMPTZ,
    pin_hash TEXT,
    config_version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.family_members (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('patient', 'caregiver')),
    display_name TEXT NOT NULL DEFAULT '',
    fcm_token TEXT,
    alerts_muted BOOLEAN NOT NULL DEFAULT false,
    last_seen_at TIMESTAMPTZ,
    last_synced_config_version BIGINT NOT NULL DEFAULT 0,
    last_synced_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (family_id, user_id)
);

-- Compatibilidade idempotente para bancos já criados antes desta coluna
ALTER TABLE public.family_members
    ADD COLUMN IF NOT EXISTS alerts_muted BOOLEAN NOT NULL DEFAULT false;

-- Garante exatamente 1 paciente por família (permite transferência segura de celular)
CREATE UNIQUE INDEX IF NOT EXISTS one_patient_per_family
    ON public.family_members (family_id)
    WHERE role = 'patient';

CREATE INDEX IF NOT EXISTS idx_family_members_user_id
    ON public.family_members (user_id);

CREATE TABLE IF NOT EXISTS public.pairing_codes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    code TEXT NOT NULL,
    qr_token TEXT NOT NULL UNIQUE,
    purpose TEXT NOT NULL CHECK (purpose IN ('caregiver_join', 'patient_transfer')),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    failed_attempts INT NOT NULL DEFAULT 0,
    created_by_user_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_pairing_codes_lookup
    ON public.pairing_codes (code, expires_at)
    WHERE used_at IS NULL;

CREATE TABLE IF NOT EXISTS public.pairing_attempts (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_pairing_attempts_user_time
    ON public.pairing_attempts (user_id, attempted_at);

CREATE TABLE IF NOT EXISTS public.medications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    dosage_display TEXT NOT NULL,
    instructions TEXT NOT NULL DEFAULT '',
    photo_storage_key TEXT,
    photo_updated_at_utc TIMESTAMPTZ,
    schedule_type TEXT NOT NULL CHECK (schedule_type IN ('DAILY_FIXED', 'WEEKLY_DAYS', 'INTERVAL_HOURS', 'PRN')),
    times TEXT[] NOT NULL DEFAULT '{}',
    weekdays_mask INT NOT NULL DEFAULT 127, -- bit 0 = Seg .. bit 6 = Dom
    interval_hours INT,
    interval_start_time TEXT,
    start_date DATE NOT NULL DEFAULT CURRENT_DATE,
    end_date DATE,
    delay_tolerance_minutes INT CHECK (delay_tolerance_minutes IS NULL OR delay_tolerance_minutes >= 5),
    is_active BOOLEAN NOT NULL DEFAULT true,
    archived_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_medications_family_active
    ON public.medications (family_id)
    WHERE archived_at IS NULL AND is_active = true;

CREATE TABLE IF NOT EXISTS public.dose_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    medication_id UUID NOT NULL REFERENCES public.medications(id) ON DELETE RESTRICT,
    medication_name_snapshot TEXT NOT NULL DEFAULT '',
    dosage_snapshot TEXT NOT NULL DEFAULT '',
    scheduled_local_date DATE NOT NULL,
    scheduled_local_time TIME NOT NULL,
    scheduled_at_utc TIMESTAMPTZ NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'TAKEN', 'SNOOZED', 'SKIPPED')),
    taken_at_utc TIMESTAMPTZ,
    snooze_count INT NOT NULL DEFAULT 0,
    snoozed_until_utc TIMESTAMPTZ,
    skip_reason TEXT,
    actor_role TEXT NOT NULL DEFAULT 'SYSTEM' CHECK (actor_role IN ('PATIENT', 'CAREGIVER', 'SYSTEM')),
    actor_user_id UUID,
    delay_alert_sent_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (medication_id, scheduled_local_date, scheduled_local_time)
);

CREATE INDEX IF NOT EXISTS idx_dose_logs_family_date
    ON public.dose_logs (family_id, scheduled_local_date);

CREATE TABLE IF NOT EXISTS public.prn_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    medication_id UUID NOT NULL REFERENCES public.medications(id) ON DELETE RESTRICT,
    medication_name_snapshot TEXT NOT NULL DEFAULT '',
    dosage_snapshot TEXT NOT NULL DEFAULT '',
    taken_at_utc TIMESTAMPTZ NOT NULL DEFAULT now(),
    note TEXT,
    actor_role TEXT NOT NULL DEFAULT 'PATIENT' CHECK (actor_role IN ('PATIENT', 'CAREGIVER', 'SYSTEM')),
    actor_user_id UUID
);

CREATE INDEX IF NOT EXISTS idx_prn_logs_family_time
    ON public.prn_logs (family_id, taken_at_utc DESC);

CREATE TABLE IF NOT EXISTS public.pause_periods (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    reason TEXT,
    started_at_utc TIMESTAMPTZ NOT NULL,
    ended_at_utc TIMESTAMPTZ,
    created_by_user_id UUID
);

CREATE INDEX IF NOT EXISTS idx_pause_periods_family
    ON public.pause_periods (family_id, started_at_utc DESC);

CREATE TABLE IF NOT EXISTS public.push_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id UUID NOT NULL REFERENCES public.families(id) ON DELETE CASCADE,
    idempotency_key TEXT UNIQUE,
    event_type TEXT NOT NULL CHECK (event_type IN ('DELAYED_DOSE', 'SKIPPED_DOSE', 'PRN_LOGGED', 'SYNC_MEDICATIONS', 'PAUSE_CHANGED')),
    target_role TEXT NOT NULL CHECK (target_role IN ('caregiver', 'patient')),
    exclude_user_id UUID,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    data JSONB NOT NULL DEFAULT '{}'::jsonb,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'processing', 'sent', 'failed')),
    attempts INT NOT NULL DEFAULT 0,
    claimed_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_push_outbox_pending
    ON public.push_outbox (status, attempts, created_at)
    WHERE status IN ('pending', 'processing') AND attempts < 5;

-- =============================================================================
-- 2. HELPER DE SEGURANÇA (SEM RECURSÃO RLS)
-- =============================================================================

CREATE OR REPLACE FUNCTION public.get_my_family_ids()
RETURNS SETOF UUID
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT family_id FROM public.family_members WHERE user_id = auth.uid();
$$;

-- Habilita RLS em todas as tabelas
ALTER TABLE public.families ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.family_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.pairing_codes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.pairing_attempts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.medications ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.dose_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.prn_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.pause_periods ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.push_outbox ENABLE ROW LEVEL SECURITY;

-- Policies (usando get_my_family_ids() para evitar recursão infinita)
DROP POLICY IF EXISTS families_select ON public.families;
CREATE POLICY families_select ON public.families
    FOR SELECT USING (id IN (SELECT public.get_my_family_ids()));

DROP POLICY IF EXISTS families_update ON public.families;
CREATE POLICY families_update ON public.families
    FOR UPDATE USING (id IN (SELECT public.get_my_family_ids()))
    WITH CHECK (id IN (SELECT public.get_my_family_ids()));

DROP POLICY IF EXISTS members_select ON public.family_members;
CREATE POLICY members_select ON public.family_members
    FOR SELECT USING (family_id IN (SELECT public.get_my_family_ids()));

-- Removido members_update_self para impedir adulteração de family_id ou role.
-- Atualizações de token/last_seen/timezone ocorrem exclusivamente pela RPC heartbeat().
DROP POLICY IF EXISTS members_update_self ON public.family_members;

DROP POLICY IF EXISTS meds_all ON public.medications;
CREATE POLICY meds_all ON public.medications
    FOR ALL USING (family_id IN (SELECT public.get_my_family_ids()))
    WITH CHECK (family_id IN (SELECT public.get_my_family_ids()));

DROP POLICY IF EXISTS dose_logs_all ON public.dose_logs;
CREATE POLICY dose_logs_all ON public.dose_logs
    FOR ALL USING (family_id IN (SELECT public.get_my_family_ids()))
    WITH CHECK (family_id IN (SELECT public.get_my_family_ids()));

DROP POLICY IF EXISTS prn_logs_all ON public.prn_logs;
CREATE POLICY prn_logs_all ON public.prn_logs
    FOR ALL USING (family_id IN (SELECT public.get_my_family_ids()))
    WITH CHECK (family_id IN (SELECT public.get_my_family_ids()));

DROP POLICY IF EXISTS pause_periods_all ON public.pause_periods;
CREATE POLICY pause_periods_all ON public.pause_periods
    FOR ALL USING (family_id IN (SELECT public.get_my_family_ids()))
    WITH CHECK (family_id IN (SELECT public.get_my_family_ids()));

-- pairing_codes, pairing_attempts e push_outbox ficam fechados para acesso direto do cliente
-- (manipulados exclusivamente via RPCs SECURITY DEFINER e service_role).

-- Bucket privado de fotos dos medicamentos (LGPD)
INSERT INTO storage.buckets (id, name, public)
VALUES ('medication-photos', 'medication-photos', false)
ON CONFLICT (id) DO NOTHING;

DROP POLICY IF EXISTS med_photos_select ON storage.objects;
CREATE POLICY med_photos_select ON storage.objects
    FOR SELECT USING (
        bucket_id = 'medication-photos'
        AND (storage.foldername(name))[1] IN (SELECT f::text FROM public.get_my_family_ids() AS f)
    );

DROP POLICY IF EXISTS med_photos_insert ON storage.objects;
CREATE POLICY med_photos_insert ON storage.objects
    FOR INSERT WITH CHECK (
        bucket_id = 'medication-photos'
        AND (storage.foldername(name))[1] IN (SELECT f::text FROM public.get_my_family_ids() AS f)
    );

DROP POLICY IF EXISTS med_photos_update ON storage.objects;
CREATE POLICY med_photos_update ON storage.objects
    FOR UPDATE USING (
        bucket_id = 'medication-photos'
        AND (storage.foldername(name))[1] IN (SELECT f::text FROM public.get_my_family_ids() AS f)
    );

DROP POLICY IF EXISTS med_photos_delete ON storage.objects;
CREATE POLICY med_photos_delete ON storage.objects
    FOR DELETE USING (
        bucket_id = 'medication-photos'
        AND (storage.foldername(name))[1] IN (SELECT f::text FROM public.get_my_family_ids() AS f)
    );

-- =============================================================================
-- 3. RPCs SEGURAS (PAREAMENTO, TRANSFERÊNCIA, HEARTBEAT, PIN, REVOGAÇÃO)
-- =============================================================================

CREATE OR REPLACE FUNCTION public.create_family(
    p_family_name TEXT,
    p_patient_name TEXT,
    p_timezone TEXT,
    p_pin_hash TEXT,
    p_fcm_token TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_family_id UUID;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação anônima necessária';
    END IF;

    INSERT INTO public.families (name, patient_name, timezone, pin_hash)
    VALUES (
        COALESCE(NULLIF(trim(p_family_name), ''), 'Família'),
        COALESCE(NULLIF(trim(p_patient_name), ''), 'Mamãe'),
        COALESCE(NULLIF(trim(p_timezone), ''), 'America/Sao_Paulo'),
        p_pin_hash
    )
    RETURNING id INTO v_family_id;

    INSERT INTO public.family_members (family_id, user_id, role, display_name, fcm_token, last_seen_at)
    VALUES (v_family_id, v_uid, 'patient', COALESCE(NULLIF(trim(p_patient_name), ''), 'Paciente'), p_fcm_token, now());

    RETURN jsonb_build_object('family_id', v_family_id);
END;
$$;

CREATE OR REPLACE FUNCTION public.generate_pairing_code(p_family_id UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_code TEXT;
    v_qr TEXT;
    v_expires TIMESTAMPTZ := now() + interval '15 minutes';
BEGIN
    IF v_uid IS NULL OR NOT EXISTS (
        SELECT 1 FROM public.family_members WHERE family_id = p_family_id AND user_id = v_uid
    ) THEN
        RAISE EXCEPTION 'Sem permissão para gerar código';
    END IF;

    -- Invalida códigos anteriores não usados da mesma família/propósito
    UPDATE public.pairing_codes
       SET used_at = now()
     WHERE family_id = p_family_id
       AND purpose = 'caregiver_join'
       AND used_at IS NULL;

    v_code := lpad(((abs(('x' || encode(gen_random_bytes(4), 'hex'))::bit(32)::int::bigint) % 1000000))::text, 6, '0');
    v_qr := encode(gen_random_bytes(24), 'hex');

    INSERT INTO public.pairing_codes (family_id, code, qr_token, purpose, expires_at, created_by_user_id)
    VALUES (p_family_id, v_code, v_qr, 'caregiver_join', v_expires, v_uid);

    RETURN jsonb_build_object('code', v_code, 'qr_token', v_qr, 'expires_at', v_expires);
END;
$$;

CREATE OR REPLACE FUNCTION public.join_family_by_code(
    p_code_or_token TEXT,
    p_display_name TEXT,
    p_fcm_token TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_attempts INT;
    v_clean TEXT := trim(p_code_or_token);
    v_pair RECORD;
    v_fam RECORD;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação necessária';
    END IF;

    -- Rate limit: máx. 5 tentativas em 15 minutos por usuário
    SELECT count(*) INTO v_attempts
      FROM public.pairing_attempts
     WHERE user_id = v_uid
       AND attempted_at > now() - interval '15 minutes';

    IF v_attempts >= 5 THEN
        RAISE EXCEPTION 'Muitas tentativas. Aguarde 15 minutos e tente novamente.';
    END IF;

    SELECT * INTO v_pair
      FROM public.pairing_codes
     WHERE purpose = 'caregiver_join'
       AND used_at IS NULL
       AND expires_at > now()
       AND failed_attempts < 10
       AND (code = v_clean OR qr_token = v_clean)
     ORDER BY created_at DESC
     LIMIT 1
     FOR UPDATE SKIP LOCKED;

    IF NOT FOUND THEN
        INSERT INTO public.pairing_attempts (user_id) VALUES (v_uid);
        -- Incrementa tentativas falhas globais nos códigos ativos para barrar força bruta multi-UID
        UPDATE public.pairing_codes
           SET failed_attempts = failed_attempts + 1,
               used_at = CASE WHEN failed_attempts + 1 >= 10 THEN now() ELSE NULL END
         WHERE purpose = 'caregiver_join'
           AND used_at IS NULL
           AND expires_at > now();
        RAISE EXCEPTION 'Código inválido ou expirado';
    END IF;

    UPDATE public.pairing_codes SET used_at = now() WHERE id = v_pair.id;

    INSERT INTO public.family_members (family_id, user_id, role, display_name, fcm_token, last_seen_at)
    VALUES (
        v_pair.family_id,
        v_uid,
        'caregiver',
        COALESCE(NULLIF(trim(p_display_name), ''), 'Cuidador'),
        p_fcm_token,
        now()
    )
    ON CONFLICT (family_id, user_id) DO UPDATE
        SET display_name = EXCLUDED.display_name,
            fcm_token = COALESCE(EXCLUDED.fcm_token, public.family_members.fcm_token),
            last_seen_at = now();

    SELECT * INTO v_fam FROM public.families WHERE id = v_pair.family_id;

    RETURN jsonb_build_object(
        'family_id', v_fam.id,
        'family_name', v_fam.name,
        'patient_name', v_fam.patient_name
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.create_patient_transfer_code(p_family_id UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_code TEXT;
    v_qr TEXT;
    v_expires TIMESTAMPTZ := now() + interval '15 minutes';
BEGIN
    IF v_uid IS NULL OR NOT EXISTS (
        SELECT 1 FROM public.family_members
         WHERE family_id = p_family_id AND user_id = v_uid AND role = 'caregiver'
    ) THEN
        RAISE EXCEPTION 'Apenas um cuidador vinculado pode gerar código de transferência';
    END IF;

    UPDATE public.pairing_codes
       SET used_at = now()
     WHERE family_id = p_family_id AND purpose = 'patient_transfer' AND used_at IS NULL;

    v_code := lpad(((abs(('x' || encode(gen_random_bytes(4), 'hex'))::bit(32)::int::bigint) % 1000000))::text, 6, '0');
    v_qr := encode(gen_random_bytes(24), 'hex');

    INSERT INTO public.pairing_codes (family_id, code, qr_token, purpose, expires_at, created_by_user_id)
    VALUES (p_family_id, v_code, v_qr, 'patient_transfer', v_expires, v_uid);

    RETURN jsonb_build_object('code', v_code, 'qr_token', v_qr, 'expires_at', v_expires);
END;
$$;

CREATE OR REPLACE FUNCTION public.claim_patient_transfer(
    p_code_or_token TEXT,
    p_fcm_token TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_attempts INT;
    v_clean TEXT := trim(p_code_or_token);
    v_pair RECORD;
    v_fam RECORD;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação necessária';
    END IF;

    SELECT count(*) INTO v_attempts
      FROM public.pairing_attempts
     WHERE user_id = v_uid AND attempted_at > now() - interval '15 minutes';
    IF v_attempts >= 5 THEN
        RAISE EXCEPTION 'Muitas tentativas. Aguarde 15 minutos.';
    END IF;

    SELECT * INTO v_pair
      FROM public.pairing_codes
     WHERE purpose = 'patient_transfer'
       AND used_at IS NULL
       AND expires_at > now()
       AND failed_attempts < 10
       AND (code = v_clean OR qr_token = v_clean)
     ORDER BY created_at DESC
     LIMIT 1
     FOR UPDATE SKIP LOCKED;

    IF NOT FOUND THEN
        INSERT INTO public.pairing_attempts (user_id) VALUES (v_uid);
        UPDATE public.pairing_codes
           SET failed_attempts = failed_attempts + 1,
               used_at = CASE WHEN failed_attempts + 1 >= 10 THEN now() ELSE NULL END
         WHERE purpose = 'patient_transfer'
           AND used_at IS NULL
           AND expires_at > now();
        RAISE EXCEPTION 'Código de transferência inválido ou expirado';
    END IF;

    UPDATE public.pairing_codes SET used_at = now() WHERE id = v_pair.id;

    -- Remove o vínculo antigo de paciente e assume como novo paciente mantendo histórico intacto
    DELETE FROM public.family_members WHERE family_id = v_pair.family_id AND role = 'patient';
    DELETE FROM public.family_members WHERE family_id = v_pair.family_id AND user_id = v_uid;

    SELECT * INTO v_fam FROM public.families WHERE id = v_pair.family_id;

    INSERT INTO public.family_members (family_id, user_id, role, display_name, fcm_token, last_seen_at)
    VALUES (v_fam.id, v_uid, 'patient', v_fam.patient_name, p_fcm_token, now());

    RETURN jsonb_build_object(
        'family_id', v_fam.id,
        'family_name', v_fam.name,
        'patient_name', v_fam.patient_name
    );
END;
$$;

DROP FUNCTION IF EXISTS public.heartbeat(UUID, BIGINT, TEXT, TEXT);

CREATE OR REPLACE FUNCTION public.heartbeat(
    p_family_id UUID,
    p_synced_config_version BIGINT DEFAULT 0,
    p_timezone TEXT DEFAULT NULL,
    p_fcm_token TEXT DEFAULT NULL,
    p_alerts_muted BOOLEAN DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_role TEXT;
BEGIN
    SELECT role INTO v_role
      FROM public.family_members
     WHERE family_id = p_family_id AND user_id = v_uid;

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Dispositivo não pertence à família';
    END IF;

    UPDATE public.family_members
       SET last_seen_at = now(),
           last_synced_config_version = GREATEST(last_synced_config_version, COALESCE(p_synced_config_version, 0)),
           last_synced_at = CASE WHEN p_synced_config_version > 0 THEN now() ELSE last_synced_at END,
           fcm_token = COALESCE(NULLIF(trim(p_fcm_token), ''), fcm_token),
           alerts_muted = COALESCE(p_alerts_muted, alerts_muted)
     WHERE family_id = p_family_id AND user_id = v_uid;

    IF v_role = 'patient' AND p_timezone IS NOT NULL AND trim(p_timezone) <> '' THEN
        UPDATE public.families SET timezone = trim(p_timezone) WHERE id = p_family_id AND timezone <> trim(p_timezone);
    END IF;

    RETURN jsonb_build_object('ok', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.reset_patient_pin(
    p_family_id UUID,
    p_new_pin_hash TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM public.family_members WHERE family_id = p_family_id AND user_id = auth.uid()
    ) THEN
        RAISE EXCEPTION 'Sem permissão';
    END IF;

    UPDATE public.families
       SET pin_hash = p_new_pin_hash,
           config_version = config_version + 1,
           updated_at = now()
     WHERE id = p_family_id;
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_family_member(p_member_id UUID)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_target RECORD;
BEGIN
    SELECT * INTO v_target FROM public.family_members WHERE id = p_member_id;
    IF NOT FOUND THEN RETURN; END IF;
    IF v_target.role = 'patient' THEN
        RAISE EXCEPTION 'Use a transferência para substituir o celular do paciente';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM public.family_members
         WHERE family_id = v_target.family_id AND user_id = auth.uid()
    ) THEN
        RAISE EXCEPTION 'Sem permissão';
    END IF;

    DELETE FROM public.family_members WHERE id = p_member_id;
END;
$$;

CREATE OR REPLACE FUNCTION public.rename_family_member(
    p_member_id UUID,
    p_display_name TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_clean TEXT := trim(COALESCE(p_display_name, ''));
    v_target RECORD;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação necessária';
    END IF;
    IF v_clean = '' THEN
        RAISE EXCEPTION 'Nome inválido';
    END IF;

    SELECT * INTO v_target FROM public.family_members WHERE id = p_member_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Membro não encontrado';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.family_members
         WHERE family_id = v_target.family_id AND user_id = v_uid
    ) THEN
        RAISE EXCEPTION 'Sem permissão';
    END IF;

    UPDATE public.family_members
       SET display_name = v_clean
     WHERE id = p_member_id;

    IF v_target.role = 'patient' THEN
        UPDATE public.families
           SET patient_name = v_clean,
               updated_at = now()
         WHERE id = v_target.family_id
           AND patient_name IS DISTINCT FROM v_clean;
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.update_my_display_name(
    p_family_id UUID,
    p_display_name TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_clean TEXT := trim(COALESCE(p_display_name, ''));
    v_role TEXT;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação necessária';
    END IF;
    IF v_clean = '' THEN
        RAISE EXCEPTION 'Nome inválido';
    END IF;

    UPDATE public.family_members
       SET display_name = v_clean
     WHERE family_id = p_family_id AND user_id = v_uid
    RETURNING role INTO v_role;

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Dispositivo não pertence à família';
    END IF;

    IF v_role = 'patient' THEN
        UPDATE public.families
           SET patient_name = v_clean,
               updated_at = now()
         WHERE id = p_family_id
           AND patient_name IS DISTINCT FROM v_clean;
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.set_my_alerts_muted(
    p_family_id UUID,
    p_muted BOOLEAN
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_updated UUID;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Autenticação necessária';
    END IF;

    UPDATE public.family_members
       SET alerts_muted = COALESCE(p_muted, false),
           last_seen_at = now()
     WHERE family_id = p_family_id AND user_id = v_uid
    RETURNING id INTO v_updated;

    IF v_updated IS NULL THEN
        RAISE EXCEPTION 'Dispositivo não pertence à família';
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_patient_name_to_member()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF OLD.patient_name IS DISTINCT FROM NEW.patient_name THEN
        UPDATE public.family_members
           SET display_name = NEW.patient_name
         WHERE family_id = NEW.id
           AND role = 'patient'
           AND display_name IS DISTINCT FROM NEW.patient_name;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_sync_patient_name_to_member ON public.families;
CREATE TRIGGER trg_sync_patient_name_to_member
    AFTER UPDATE OF patient_name ON public.families
    FOR EACH ROW EXECUTE FUNCTION public.sync_patient_name_to_member();

-- =============================================================================
-- 4. VERSIONAMENTO E TRIGGERS DE PUSH (SKIP, PRN, EDIÇÃO REMOTA, PAUSA)
-- =============================================================================

CREATE OR REPLACE FUNCTION public.bump_family_config_and_notify_sync()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_fid UUID := COALESCE(NEW.family_id, OLD.family_id);
    v_ver BIGINT;
BEGIN
    UPDATE public.families
       SET config_version = config_version + 1,
           updated_at = now()
     WHERE id = v_fid
    RETURNING config_version INTO v_ver;

    INSERT INTO public.push_outbox (
        family_id, idempotency_key, event_type, target_role, exclude_user_id, title, body, data
    ) VALUES (
        v_fid,
        'sync-' || v_fid::text || '-' || v_ver::text,
        'SYNC_MEDICATIONS',
        'patient',
        auth.uid(),
        'Lista de remédios atualizada',
        'Lista de remédios atualizada pelo cuidador',
        jsonb_build_object('type', 'SYNC_MEDICATIONS', 'config_version', v_ver)
    )
    ON CONFLICT (idempotency_key) DO NOTHING;

    RETURN COALESCE(NEW, OLD);
END;
$$;

DROP TRIGGER IF EXISTS trg_meds_sync_push ON public.medications;
CREATE TRIGGER trg_meds_sync_push
    AFTER INSERT OR UPDATE OR DELETE ON public.medications
    FOR EACH ROW EXECUTE FUNCTION public.bump_family_config_and_notify_sync();

CREATE OR REPLACE FUNCTION public.notify_skip_dose()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_msg TEXT;
BEGIN
    IF NEW.status = 'SKIPPED' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'SKIPPED') THEN
        -- Suprime alertas antigos sincronizados depois de >12h offline
        IF NEW.scheduled_at_utc < now() - interval '12 hours' THEN
            RETURN NEW;
        END IF;

        v_msg := NEW.medication_name_snapshot || ' (' || to_char(NEW.scheduled_local_time, 'HH24:MI') || ')';
        IF NEW.skip_reason IS NOT NULL AND trim(NEW.skip_reason) <> '' THEN
            v_msg := v_msg || ' — Motivo: ' || NEW.skip_reason;
        END IF;

        INSERT INTO public.push_outbox (
            family_id, idempotency_key, event_type, target_role, exclude_user_id, title, body, data
        ) VALUES (
            NEW.family_id,
            'skip-' || NEW.id::text || '-' || extract(epoch FROM NEW.updated_at)::bigint::text,
            'SKIPPED_DOSE',
            'caregiver',
            NEW.actor_user_id,
            'Dose não tomada (pulada)',
            v_msg,
            jsonb_build_object('type', 'SKIPPED_DOSE', 'dose_log_id', NEW.id)
        )
        ON CONFLICT (idempotency_key) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_dose_skip_push ON public.dose_logs;
CREATE TRIGGER trg_dose_skip_push
    AFTER INSERT OR UPDATE ON public.dose_logs
    FOR EACH ROW EXECUTE FUNCTION public.notify_skip_dose();

CREATE OR REPLACE FUNCTION public.notify_prn_logged()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF NEW.taken_at_utc < now() - interval '12 hours' THEN
        RETURN NEW;
    END IF;

    INSERT INTO public.push_outbox (
        family_id, idempotency_key, event_type, target_role, exclude_user_id, title, body, data
    ) VALUES (
        NEW.family_id,
        'prn-' || NEW.id::text,
        'PRN_LOGGED',
        'caregiver',
        NEW.actor_user_id,
        'Remédio "se necessário" registrado',
        NEW.medication_name_snapshot || ' (' || NEW.dosage_snapshot || ')' ||
            CASE WHEN NEW.note IS NOT NULL AND trim(NEW.note) <> '' THEN ' — ' || NEW.note ELSE '' END,
        jsonb_build_object('type', 'PRN_LOGGED', 'prn_log_id', NEW.id)
    )
    ON CONFLICT (idempotency_key) DO NOTHING;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_prn_push ON public.prn_logs;
CREATE TRIGGER trg_prn_push
    AFTER INSERT ON public.prn_logs
    FOR EACH ROW EXECUTE FUNCTION public.notify_prn_logged();

CREATE OR REPLACE FUNCTION public.notify_pause_changed()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF (OLD.is_paused IS DISTINCT FROM NEW.is_paused)
        OR (OLD.tts_enabled IS DISTINCT FROM NEW.tts_enabled)
        OR (OLD.snooze_minutes IS DISTINCT FROM NEW.snooze_minutes)
        OR (OLD.default_delay_minutes IS DISTINCT FROM NEW.default_delay_minutes) THEN

        NEW.config_version := OLD.config_version + 1;
        NEW.updated_at := now();

        INSERT INTO public.push_outbox (
            family_id, idempotency_key, event_type, target_role, exclude_user_id, title, body, data
        ) VALUES (
            NEW.id,
            'cfg-' || NEW.id::text || '-' || NEW.config_version::text,
            'PAUSE_CHANGED',
            'patient',
            auth.uid(),
            CASE WHEN NEW.is_paused THEN 'Alarmes pausados (Hospital)' ELSE 'Configurações atualizadas' END,
            CASE WHEN NEW.is_paused THEN COALESCE(NEW.pause_reason, 'Todos os alarmes foram pausados.')
                 ELSE 'Lista de remédios atualizada pelo cuidador' END,
            jsonb_build_object('type', 'PAUSE_CHANGED', 'config_version', NEW.config_version)
        )
        ON CONFLICT (idempotency_key) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_family_cfg_push ON public.families;
CREATE TRIGGER trg_family_cfg_push
    BEFORE UPDATE ON public.families
    FOR EACH ROW EXECUTE FUNCTION public.notify_pause_changed();

-- =============================================================================
-- 5. AVALIAÇÃO DE AGENDA NO SERVIDOR (PARIDADE 1:1 COM KOTLIN) + PG_CRON
-- =============================================================================

CREATE OR REPLACE FUNCTION public.expand_due_slots_for_family(
    p_family_id UUID,
    p_now TIMESTAMPTZ DEFAULT now()
)
RETURNS TABLE (
    medication_id UUID,
    medication_name TEXT,
    dosage_display TEXT,
    scheduled_local_date DATE,
    scheduled_local_time TIME,
    scheduled_at_utc TIMESTAMPTZ,
    tolerance_minutes INT
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_fam RECORD;
    v_local_now TIMESTAMP;
    v_date DATE;
    v_med RECORD;
    v_t TEXT;
    v_time TIME;
    v_dow_bit INT;
    v_anchor TIMESTAMP;
    v_day_start TIMESTAMP;
    v_day_end TIMESTAMP;
    v_hours_diff DOUBLE PRECISION;
    v_k BIGINT;
    v_candidate TIMESTAMP;
    v_sched_utc TIMESTAMPTZ;
BEGIN
    SELECT * INTO v_fam FROM public.families WHERE id = p_family_id;
    IF NOT FOUND THEN RETURN; END IF;

    -- Verifica auto-retomada de pausa com data/hora
    IF v_fam.is_paused AND (v_fam.paused_until_utc IS NULL OR p_now < v_fam.paused_until_utc) THEN
        RETURN;
    END IF;

    v_local_now := p_now AT TIME ZONE v_fam.timezone;

    -- Checa ontem e hoje (cobre virada de meia-noite e doses da madrugada 00:00 / 00:05)
    FOR v_date IN SELECT d::date FROM generate_series((v_local_now::date - 1), v_local_now::date, interval '1 day') AS d
    LOOP
        v_dow_bit := 1 << (EXTRACT(ISODOW FROM v_date)::int - 1); -- Seg=1->bit0 .. Dom=7->bit6

        FOR v_med IN
            SELECT * FROM public.medications
             WHERE family_id = p_family_id
               AND is_active = true
               AND archived_at IS NULL
               AND schedule_type <> 'PRN'
               AND start_date <= v_date
               AND (end_date IS NULL OR end_date >= v_date)
        LOOP
            IF v_med.schedule_type = 'DAILY_FIXED'
               OR (v_med.schedule_type = 'WEEKLY_DAYS' AND (v_med.weekdays_mask & v_dow_bit) <> 0) THEN
                FOREACH v_t IN ARRAY v_med.times LOOP
                    IF trim(v_t) !~ '^([01][0-9]|2[0-3]):[0-5][0-9]' THEN
                        CONTINUE;
                    END IF;
                    v_time := (left(trim(v_t), 5) || ':00')::time;
                    v_sched_utc := (v_date + v_time) AT TIME ZONE v_fam.timezone;
                    IF v_sched_utc <= p_now THEN
                        medication_id := v_med.id;
                        medication_name := v_med.name;
                        dosage_display := v_med.dosage_display;
                        scheduled_local_date := v_date;
                        scheduled_local_time := v_time;
                        scheduled_at_utc := v_sched_utc;
                        tolerance_minutes := COALESCE(v_med.delay_tolerance_minutes, v_fam.default_delay_minutes);
                        RETURN NEXT;
                    END IF;
                END LOOP;

            ELSIF v_med.schedule_type = 'INTERVAL_HOURS'
                  AND v_med.interval_hours IS NOT NULL
                  AND v_med.interval_hours BETWEEN 1 AND 720 THEN
                v_t := COALESCE(NULLIF(trim(v_med.interval_start_time), ''), v_med.times[1]);
                IF v_t IS NULL OR trim(v_t) !~ '^([01][0-9]|2[0-3]):[0-5][0-9]' THEN
                    CONTINUE;
                END IF;
                v_time := (left(trim(v_t), 5) || ':00')::time;
                v_anchor := v_med.start_date + v_time;
                v_day_start := v_date::timestamp;
                v_day_end := (v_date + 1)::timestamp;

                IF v_anchor <= v_day_end THEN
                    v_hours_diff := EXTRACT(EPOCH FROM (v_day_start - v_anchor)) / 3600.0;
                    IF v_hours_diff <= 0 THEN
                        v_k := 0;
                    ELSE
                        v_k := ceil(v_hours_diff / v_med.interval_hours)::bigint;
                    END IF;
                    WHILE v_k > 0 AND (v_anchor + make_interval(hours => ((v_k - 1) * v_med.interval_hours)::int)) >= v_day_start LOOP
                        v_k := v_k - 1;
                    END LOOP;

                    LOOP
                        v_candidate := v_anchor + make_interval(hours => (v_k * v_med.interval_hours)::int);
                        EXIT WHEN v_candidate >= v_day_end;
                        IF v_candidate >= v_day_start THEN
                            v_sched_utc := v_candidate AT TIME ZONE v_fam.timezone;
                            IF v_sched_utc <= p_now THEN
                                medication_id := v_med.id;
                                medication_name := v_med.name;
                                dosage_display := v_med.dosage_display;
                                scheduled_local_date := v_date;
                                scheduled_local_time := v_candidate::time;
                                scheduled_at_utc := v_sched_utc;
                                tolerance_minutes := COALESCE(v_med.delay_tolerance_minutes, v_fam.default_delay_minutes);
                                RETURN NEXT;
                            END IF;
                        END IF;
                        v_k := v_k + 1;
                    END LOOP;
                END IF;
            END IF;
        END LOOP;
    END LOOP;
END;
$$;

-- Trigger de proteção contra sobrescrita stale e perda de delay_alert_sent_at/snapshots
CREATE OR REPLACE FUNCTION public.guard_dose_log_update()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    NEW.delay_alert_sent_at := COALESCE(NEW.delay_alert_sent_at, OLD.delay_alert_sent_at);
    IF NEW.medication_name_snapshot IS NULL OR trim(NEW.medication_name_snapshot) = '' THEN
        NEW.medication_name_snapshot := OLD.medication_name_snapshot;
    END IF;
    IF NEW.dosage_snapshot IS NULL OR trim(NEW.dosage_snapshot) = '' THEN
        NEW.dosage_snapshot := OLD.dosage_snapshot;
    END IF;

    -- Nunca permite que um PENDING não-cuidador sobrescreva um TAKEN confirmado
    IF OLD.status = 'TAKEN' AND OLD.taken_at_utc IS NOT NULL
       AND NEW.status = 'PENDING' AND NEW.actor_role <> 'CAREGIVER' THEN
        RETURN OLD;
    END IF;

    -- Ignora gravações com updated_at mais antigo que o estado atual (exceto marcação interna de alerta)
    IF NEW.updated_at < OLD.updated_at
       AND NEW.delay_alert_sent_at IS NOT DISTINCT FROM OLD.delay_alert_sent_at THEN
        RETURN OLD;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_guard_dose_log_update ON public.dose_logs;
CREATE TRIGGER trg_guard_dose_log_update
    BEFORE UPDATE ON public.dose_logs
    FOR EACH ROW EXECUTE FUNCTION public.guard_dose_log_update();

-- Claim atômico para a Edge Function send-push (evita duplicatas em execuções concorrentes)
CREATE OR REPLACE FUNCTION public.claim_pending_outbox(p_limit INT DEFAULT 50)
RETURNS SETOF public.push_outbox
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    RETURN QUERY
    WITH candidates AS (
        SELECT id
          FROM public.push_outbox
         WHERE attempts < 5
           AND (
               status = 'pending'
               OR (status = 'processing' AND claimed_at < now() - interval '5 minutes')
           )
         ORDER BY created_at ASC
         LIMIT LEAST(GREATEST(COALESCE(p_limit, 50), 1), 100)
         FOR UPDATE SKIP LOCKED
    )
    UPDATE public.push_outbox po
       SET status = 'processing',
           claimed_at = now()
      FROM candidates c
     WHERE po.id = c.id
    RETURNING po.*;
END;
$$;

CREATE OR REPLACE FUNCTION public.dispatch_pending_outbox()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_has_pending BOOLEAN;
    v_func_url TEXT;
    v_push_secret TEXT;
BEGIN
    SELECT EXISTS (
        SELECT 1 FROM public.push_outbox
         WHERE attempts < 5
           AND (status = 'pending' OR (status = 'processing' AND claimed_at < now() - interval '5 minutes'))
    ) INTO v_has_pending;

    -- Só chama a Edge Function se realmente houver alerta pendente (economiza cota gratuita)
    IF NOT v_has_pending THEN
        RETURN;
    END IF;

    SELECT decrypted_secret INTO v_func_url
      FROM vault.decrypted_secrets WHERE name = 'send_push_url' LIMIT 1;
    SELECT decrypted_secret INTO v_push_secret
      FROM vault.decrypted_secrets WHERE name = 'push_webhook_secret' LIMIT 1;

    IF v_func_url IS NULL OR v_push_secret IS NULL THEN
        RETURN;
    END IF;

    PERFORM net.http_post(
        url := v_func_url,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'X-Push-Secret', v_push_secret
        ),
        body := '{}'::jsonb
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.check_delayed_doses()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_fam RECORD;
    v_slot RECORD;
    v_patient_last_seen TIMESTAMPTZ;
    v_grp RECORD;
    v_med_list TEXT;
    v_offline_note TEXT;
    v_first_3 TEXT[];
    v_extra INT;
    v_key_hash TEXT;
BEGIN
    -- Auto-retoma famílias cuja pausa temporária já expirou
    UPDATE public.families
       SET is_paused = false, pause_reason = NULL, paused_at_utc = NULL, paused_until_utc = NULL
     WHERE is_paused = true AND paused_until_utc IS NOT NULL AND paused_until_utc <= now();

    FOR v_fam IN SELECT * FROM public.families WHERE is_paused = false LOOP
        SELECT last_seen_at INTO v_patient_last_seen
          FROM public.family_members
         WHERE family_id = v_fam.id AND role = 'patient'
         LIMIT 1;

        -- 1. Materializa e identifica doses atrasadas ainda sem alerta
        FOR v_slot IN SELECT * FROM public.expand_due_slots_for_family(v_fam.id, now()) LOOP
            -- Ignora horários que caíram dentro de algum período de internação/hospital
            IF EXISTS (
                SELECT 1 FROM public.pause_periods pp
                 WHERE pp.family_id = v_fam.id
                   AND v_slot.scheduled_at_utc >= pp.started_at_utc
                   AND (pp.ended_at_utc IS NULL OR v_slot.scheduled_at_utc <= pp.ended_at_utc)
            ) THEN
                CONTINUE;
            END IF;

            -- Só alerta após tolerância configurada (contando a partir do horário original)
            IF now() < v_slot.scheduled_at_utc + make_interval(mins => v_slot.tolerance_minutes) THEN
                CONTINUE;
            END IF;

            -- Ignora janelas muito antigas (>12h) para evitar enxurrada ao reativar
            IF v_slot.scheduled_at_utc < now() - interval '12 hours' THEN
                CONTINUE;
            END IF;

            INSERT INTO public.dose_logs (
                family_id, medication_id, medication_name_snapshot, dosage_snapshot,
                scheduled_local_date, scheduled_local_time, scheduled_at_utc,
                status, actor_role, updated_at
            ) VALUES (
                v_fam.id, v_slot.medication_id, v_slot.medication_name, v_slot.dosage_display,
                v_slot.scheduled_local_date, v_slot.scheduled_local_time, v_slot.scheduled_at_utc,
                'PENDING', 'SYSTEM', now()
            )
            ON CONFLICT (medication_id, scheduled_local_date, scheduled_local_time) DO NOTHING;
        END LOOP;

        -- 2. Agrupa atrasos pelo mesmo horário em UM ÚNICO push consolidado por conjunto atrasado
        FOR v_grp IN
            SELECT
                dl.scheduled_local_date,
                dl.scheduled_local_time,
                min(dl.scheduled_at_utc) AS scheduled_at_utc,
                array_agg(dl.medication_name_snapshot ORDER BY dl.medication_name_snapshot) AS names,
                array_agg(dl.id ORDER BY dl.id) AS log_ids,
                bool_or(dl.status = 'SNOOZED') AS any_snoozed
            FROM public.dose_logs dl
            LEFT JOIN public.medications m ON m.id = dl.medication_id
            WHERE dl.family_id = v_fam.id
              AND dl.status IN ('PENDING', 'SNOOZED')
              AND dl.delay_alert_sent_at IS NULL
              AND dl.scheduled_at_utc >= now() - interval '12 hours'
              AND now() >= dl.scheduled_at_utc + make_interval(mins => COALESCE(m.delay_tolerance_minutes, v_fam.default_delay_minutes))
              AND NOT EXISTS (
                  SELECT 1 FROM public.pause_periods pp
                   WHERE pp.family_id = v_fam.id
                     AND dl.scheduled_at_utc >= pp.started_at_utc
                     AND (pp.ended_at_utc IS NULL OR dl.scheduled_at_utc <= pp.ended_at_utc)
              )
            GROUP BY dl.scheduled_local_date, dl.scheduled_local_time
        LOOP
            v_first_3 := v_grp.names[1:3];
            v_extra := GREATEST(0, COALESCE(array_length(v_grp.names, 1), 0) - 3);
            v_med_list := array_to_string(v_first_3, ', ') ||
                CASE WHEN v_extra > 0 THEN ' +' || v_extra::text ELSE '' END;

            IF v_patient_last_seen IS NULL OR v_patient_last_seen < v_grp.scheduled_at_utc - interval '5 minutes' THEN
                v_offline_note := ' • Celular do paciente sem sinal/offline';
            ELSE
                v_offline_note := '';
            END IF;

            -- Inclui hash dos IDs para suportar tolerâncias diferentes no mesmo horário
            v_key_hash := left(md5(array_to_string(v_grp.log_ids, ',')), 8);

            INSERT INTO public.push_outbox (
                family_id, idempotency_key, event_type, target_role, title, body, data
            ) VALUES (
                v_fam.id,
                'delay-' || v_fam.id::text || '-' || v_grp.scheduled_local_date::text || '-' || to_char(v_grp.scheduled_local_time, 'HH24:MI') || '-' || v_key_hash,
                'DELAYED_DOSE',
                'caregiver',
                CASE
                    WHEN COALESCE(array_length(v_grp.names, 1), 0) > 1
                        THEN array_length(v_grp.names, 1)::text || ' remédios das ' || to_char(v_grp.scheduled_local_time, 'HH24:MI') || ' em atraso'
                    ELSE 'Remédio das ' || to_char(v_grp.scheduled_local_time, 'HH24:MI') || ' em atraso'
                END,
                v_med_list ||
                    CASE WHEN v_grp.any_snoozed THEN ' (foi adiado)' ELSE '' END ||
                    v_offline_note,
                jsonb_build_object(
                    'type', 'DELAYED_DOSE',
                    'scheduled_date', v_grp.scheduled_local_date,
                    'scheduled_time', to_char(v_grp.scheduled_local_time, 'HH24:MI')
                )
            )
            ON CONFLICT (idempotency_key) DO NOTHING;

            UPDATE public.dose_logs
               SET delay_alert_sent_at = now()
             WHERE id = ANY(v_grp.log_ids);
        END LOOP;
    END LOOP;

    -- Dispara Edge Function apenas se houver linha pendente na outbox
    PERFORM public.dispatch_pending_outbox();
END;
$$;

-- =============================================================================
-- 6. RESTRIÇÃO DE PRIVILÉGIOS (SECURITY DEFINER HARDENING)
-- =============================================================================

-- Funções internas/cron/triggers: revoga acesso público/anon/authenticated
REVOKE ALL ON FUNCTION public.expand_due_slots_for_family(UUID, TIMESTAMPTZ) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.dispatch_pending_outbox() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.check_delayed_doses() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_pending_outbox(INT) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_pending_outbox(INT) TO service_role;

REVOKE ALL ON FUNCTION public.bump_family_config_and_notify_sync() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.notify_skip_dose() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.notify_prn_logged() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.notify_pause_changed() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.guard_dose_log_update() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.sync_patient_name_to_member() FROM PUBLIC, anon, authenticated;

-- RPCs do app: acessíveis somente para usuários autenticados (Anonymous Auth)
REVOKE ALL ON FUNCTION public.create_family(TEXT, TEXT, TEXT, TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_family(TEXT, TEXT, TEXT, TEXT, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.generate_pairing_code(UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.generate_pairing_code(UUID) TO authenticated;
REVOKE ALL ON FUNCTION public.join_family_by_code(TEXT, TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.join_family_by_code(TEXT, TEXT, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.create_patient_transfer_code(UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_patient_transfer_code(UUID) TO authenticated;
REVOKE ALL ON FUNCTION public.claim_patient_transfer(TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.claim_patient_transfer(TEXT, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.heartbeat(UUID, BIGINT, TEXT, TEXT, BOOLEAN) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.heartbeat(UUID, BIGINT, TEXT, TEXT, BOOLEAN) TO authenticated;
REVOKE ALL ON FUNCTION public.reset_patient_pin(UUID, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reset_patient_pin(UUID, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.revoke_family_member(UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.revoke_family_member(UUID) TO authenticated;
REVOKE ALL ON FUNCTION public.rename_family_member(UUID, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.rename_family_member(UUID, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.update_my_display_name(UUID, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.update_my_display_name(UUID, TEXT) TO authenticated;
REVOKE ALL ON FUNCTION public.set_my_alerts_muted(UUID, BOOLEAN) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.set_my_alerts_muted(UUID, BOOLEAN) TO authenticated;

-- Agenda checagem a cada 1 minuto
SELECT cron.unschedule('hora-do-remedio-delay-check')
 WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'hora-do-remedio-delay-check');

SELECT cron.schedule(
    'hora-do-remedio-delay-check',
    '* * * * *',
    $$SELECT public.check_delayed_doses();$$
);

-- Publicação Realtime
DO $$
DECLARE
    v_tbl TEXT;
BEGIN
    FOREACH v_tbl IN ARRAY ARRAY['families', 'family_members', 'medications', 'dose_logs', 'prn_logs', 'pause_periods'] LOOP
        IF NOT EXISTS (
            SELECT 1 FROM pg_publication_tables
             WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = v_tbl
        ) THEN
            EXECUTE format('ALTER PUBLICATION supabase_realtime ADD TABLE public.%I', v_tbl);
        END IF;
    END LOOP;
END;
$$;
