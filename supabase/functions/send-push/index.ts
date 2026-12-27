// Supabase Edge Function: send-push
// Zero-dependency Deno handler using Web Crypto RS256 JWT -> Google OAuth2 -> FCM HTTP v1.
// Hardened with:
//   - atomic outbox claiming via claim_pending_outbox() RPC (FOR UPDATE SKIP LOCKED)
//   - data-only HIGH-priority Android pushes so onMessageReceived() always runs in background
//     to post on CHANNEL_CAREGIVER_ALERTS and trigger SyncWorker.enqueueExpedited()
//   - per-target partial failure retries & dead-token pruning (UNREGISTERED / INVALID_ARGUMENT)

import { createClient } from "jsr:@supabase/supabase-js@2";

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

interface OutboxRow {
  id: string;
  family_id: string;
  event_type: string;
  target_role: "caregiver" | "patient";
  exclude_user_id: string | null;
  title: string;
  body: string;
  data: Record<string, unknown>;
  attempts: number;
}

let cachedAccessToken: { token: string; expiresAtMs: number } | null = null;

function constantTimeEqual(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0;
}

function base64UrlEncode(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const stripped = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const raw = atob(stripped);
  const bytes = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) {
    bytes[i] = raw.charCodeAt(i);
  }
  return bytes.buffer;
}

async function getGoogleAccessToken(sa: ServiceAccount): Promise<string> {
  const now = Date.now();
  if (cachedAccessToken && cachedAccessToken.expiresAtMs > now + 60_000) {
    return cachedAccessToken.token;
  }

  const nowSec = Math.floor(now / 1000);
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64UrlEncode(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      iat: nowSec,
      exp: nowSec + 3600,
    }),
  );
  const unsigned = `${header}.${claim}`;

  const cryptoKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = new Uint8Array(
    await crypto.subtle.sign("RSASSA-PKCS1-v1_5", cryptoKey, new TextEncoder().encode(unsigned)),
  );
  const jwt = `${unsigned}.${base64UrlEncode(sig)}`;

  const tokenResp = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });

  if (!tokenResp.ok) {
    throw new Error(`OAuth2 token error ${tokenResp.status}: ${await tokenResp.text()}`);
  }
  const tokenJson = await tokenResp.json();
  cachedAccessToken = {
    token: tokenJson.access_token,
    expiresAtMs: now + 50 * 60_000, // cache ~50 min
  };
  return cachedAccessToken.token;
}

async function sendFcmMessage(
  projectId: string,
  accessToken: string,
  fcmToken: string,
  row: OutboxRow,
): Promise<{ ok: boolean; deadToken: boolean; error?: string }> {
  const stringData: Record<string, string> = {
    type: row.event_type,
    title: row.title,
    body: row.body,
  };
  for (const [k, v] of Object.entries(row.data ?? {})) {
    stringData[k] = String(v ?? "");
  }

  // Data-only HIGH priority payload so HoraDoRemedioMessagingService.onMessageReceived()
  // ALWAYS runs in background, posts on the proper Android notification channel, and runs SyncWorker.
  const payload = {
    message: {
      token: fcmToken,
      data: stringData,
      android: {
        priority: "HIGH",
      },
    },
  };

  const resp = await fetch(
    `https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(payload),
    },
  );

  if (resp.ok) {
    return { ok: true, deadToken: false };
  }
  const errBody = await resp.text();
  const deadToken =
    resp.status === 404 ||
    errBody.includes("UNREGISTERED") ||
    (resp.status === 400 && errBody.includes("INVALID_ARGUMENT"));
  return { ok: false, deadToken, error: `HTTP ${resp.status}: ${errBody.slice(0, 300)}` };
}

Deno.serve(async (req) => {
  const expectedSecret = Deno.env.get("PUSH_WEBHOOK_SECRET") ?? "";
  const providedSecret = req.headers.get("X-Push-Secret") ?? "";
  if (!expectedSecret || !constantTimeEqual(providedSecret, expectedSecret)) {
    return new Response(JSON.stringify({ error: "Unauthorized" }), { status: 401 });
  }

  const saRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!saRaw || !supabaseUrl || !serviceRoleKey) {
    return new Response(JSON.stringify({ error: "Missing env secrets" }), { status: 500 });
  }

  const sa: ServiceAccount = JSON.parse(saRaw);
  const supabase = createClient(supabaseUrl, serviceRoleKey);

  // Atomic claim using FOR UPDATE SKIP LOCKED prevents duplicate pushes on overlap
  const { data: rows, error: claimErr } = await supabase.rpc("claim_pending_outbox", { p_limit: 50 });

  if (claimErr) {
    return new Response(JSON.stringify({ error: claimErr.message }), { status: 500 });
  }
  if (!rows || rows.length === 0) {
    return new Response(JSON.stringify({ processed: 0 }), { status: 200 });
  }

  const accessToken = await getGoogleAccessToken(sa);
  let sentCount = 0;

  for (const row of rows as OutboxRow[]) {
    let membersQuery = supabase
      .from("family_members")
      .select("id, user_id, fcm_token")
      .eq("family_id", row.family_id)
      .eq("role", row.target_role)
      .not("fcm_token", "is", null);

    if (row.exclude_user_id) {
      membersQuery = membersQuery.neq("user_id", row.exclude_user_id);
    }
    if (row.target_role === "caregiver") {
      membersQuery = membersQuery.eq("alerts_muted", false);
    }

    const { data: targets } = await membersQuery;
    const validTargets = (targets ?? []).filter((t) => Boolean(t.fcm_token));

    if (validTargets.length === 0) {
      await supabase
        .from("push_outbox")
        .update({
          status: "sent",
          claimed_at: null,
          sent_at: new Date().toISOString(),
          last_error: "No unmuted target FCM tokens",
        })
        .eq("id", row.id);
      continue;
    }

    const results = await Promise.allSettled(
      validTargets.map(async (t) => {
        const res = await sendFcmMessage(sa.project_id, accessToken, t.fcm_token as string, row);
        if (res.deadToken) {
          await supabase.from("family_members").update({ fcm_token: null }).eq("id", t.id);
        }
        return res;
      }),
    );

    const transientFailures = results.filter(
      (r) => r.status === "rejected" || (r.status === "fulfilled" && !r.value.ok && !r.value.deadToken),
    );
    const errors = transientFailures
      .map((r) => (r.status === "rejected" ? String(r.reason) : r.value.error))
      .join("; ");

    if (transientFailures.length === 0) {
      sentCount++;
      await supabase
        .from("push_outbox")
        .update({
          status: "sent",
          claimed_at: null,
          attempts: row.attempts + 1,
          sent_at: new Date().toISOString(),
          last_error: null,
        })
        .eq("id", row.id);
    } else {
      const nextAttempts = row.attempts + 1;
      await supabase
        .from("push_outbox")
        .update({
          status: nextAttempts >= 5 ? "failed" : "pending",
          claimed_at: null,
          attempts: nextAttempts,
          last_error: errors || "Transient delivery failure",
        })
        .eq("id", row.id);
    }
  }

  return new Response(JSON.stringify({ processed: rows.length, sent: sentCount }), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
});
