const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, x-client-info, apikey, content-type, x-webhook-secret",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const jsonResponse = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });

function base64UrlEncode(value: Uint8Array | string): string {
  const bytes = typeof value === "string"
    ? new TextEncoder().encode(value)
    : value;

  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);

  return btoa(binary)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

function pemToBytes(pem: string): Uint8Array {
  const base64 = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s/g, "");

  return Uint8Array.from(atob(base64), (char) => char.charCodeAt(0));
}

async function getFirebaseAccessToken(
  serviceAccount: {
    client_email: string;
    private_key: string;
    token_uri: string;
  },
): Promise<string> {
  const now = Math.floor(Date.now() / 1000);

  const header = base64UrlEncode(JSON.stringify({
    alg: "RS256",
    typ: "JWT",
  }));

  const payload = base64UrlEncode(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: serviceAccount.token_uri,
    iat: now,
    exp: now + 3600,
  }));

  const unsignedToken = `${header}.${payload}`;

  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToBytes(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );

  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(unsignedToken),
  );

  const assertion = `${unsignedToken}.${base64UrlEncode(
    new Uint8Array(signature),
  )}`;

  const response = await fetch(serviceAccount.token_uri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });

  const result = await response.json();

  if (!response.ok) {
    throw new Error("No se pudo autenticar con Firebase.");
  }

  return result.access_token;
}

// Convierte los metadatos JSONB de una notificación a pares clave-valor de texto requeridos por FCM HTTP v1
function buildFcmDataPayload(
  type: string,
  notificationId?: string,
  extraData?: unknown,
): Record<string, string> {
  const payload: Record<string, string> = { type };
  if (notificationId) {
    payload.notification_id = notificationId;
  }
  if (extraData && typeof extraData === "object" && !Array.isArray(extraData)) {
    for (const [key, value] of Object.entries(extraData as Record<string, unknown>)) {
      if (value !== null && value !== undefined) {
        payload[key] = typeof value === "string" ? value : String(value);
      }
    }
  }
  return payload;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  if (req.method !== "POST") {
    return jsonResponse({ error: "Método no permitido." }, 405);
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const supabaseAnonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const supabaseServiceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const serviceAccountBase64 = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_BASE64");
    const expectedWebhookSecret = Deno.env.get("WEBHOOK_SECRET") ?? "ecoruta_hook_2026_tulua";

    if (!supabaseUrl || !supabaseAnonKey || !serviceAccountBase64) {
      throw new Error("Falta configuración del servidor.");
    }

    const body = await req.json();
    const webhookSecretHeader = req.headers.get("x-webhook-secret");
    const isWebhookRequest = webhookSecretHeader !== null;

    let targetProfileId = "";
    let title = "";
    let messageBody = "";
    let fcmData: Record<string, string> = { type: "sistema" };
    let tokenQueryHeaders: Record<string, string>;

    if (isWebhookRequest) {
      // Modo automático disparado por el Database Webhook al insertar filas en public.notifications
      if (webhookSecretHeader !== expectedWebhookSecret) {
        return jsonResponse({ error: "Webhook no autorizado." }, 401);
      }
      if (!supabaseServiceRoleKey) {
        throw new Error("Falta SUPABASE_SERVICE_ROLE_KEY para consultas de webhook.");
      }

      const record = body?.record;
      if (!record || typeof record !== "object") {
        return jsonResponse({ skipped: true, reason: "Payload sin registro." }, 200);
      }

      targetProfileId = typeof record.profile_id === "string" ? record.profile_id.trim() : "";
      title = typeof record.title === "string" ? record.title.trim() : "";
      messageBody = typeof record.body === "string" ? record.body.trim() : "";
      const notificationType = typeof record.type === "string" && record.type.trim()
        ? record.type.trim()
        : "sistema";
      const notificationId = typeof record.id === "string" ? record.id.trim() : undefined;

      if (!targetProfileId || !title || !messageBody) {
        return jsonResponse({ skipped: true, reason: "Registro de notificación incompleto." }, 200);
      }

      fcmData = buildFcmDataPayload(notificationType, notificationId, record.data);
      tokenQueryHeaders = {
        apikey: supabaseServiceRoleKey,
        Authorization: `Bearer ${supabaseServiceRoleKey}`,
      };
    } else {
      // Modo directo autenticado con JWT de usuario para pruebas o envíos manuales
      const authorization = req.headers.get("Authorization");
      if (!authorization?.startsWith("Bearer ")) {
        return jsonResponse({ error: "No autenticado." }, 401);
      }

      const userResponse = await fetch(`${supabaseUrl}/auth/v1/user`, {
        headers: {
          apikey: supabaseAnonKey,
          Authorization: authorization,
        },
      });

      if (!userResponse.ok) {
        return jsonResponse({ error: "Sesión inválida." }, 401);
      }

      const user = await userResponse.json();
      targetProfileId = user.id;
      title = typeof body.title === "string" ? body.title.trim() : "";
      messageBody = typeof body.body === "string" ? body.body.trim() : "";

      if (
        !title || !messageBody ||
        title.length > 100 ||
        messageBody.length > 500
      ) {
        return jsonResponse({ error: "Título o mensaje inválido." }, 400);
      }

      const notificationType = typeof body.type === "string" && body.type.trim()
        ? body.type.trim()
        : "sistema";
      fcmData = buildFcmDataPayload(notificationType, undefined, body.data);
      tokenQueryHeaders = {
        apikey: supabaseAnonKey,
        Authorization: authorization,
      };
    }

    // Consulta los tokens FCM registrados para el destinatario
    const tokenUrl = new URL(`${supabaseUrl}/rest/v1/user_fcm_tokens`);
    tokenUrl.searchParams.set("select", "token");
    tokenUrl.searchParams.set("profile_id", `eq.${targetProfileId}`);

    const tokensResponse = await fetch(tokenUrl, {
      headers: tokenQueryHeaders,
    });

    if (!tokensResponse.ok) {
      throw new Error("No se pudieron consultar los dispositivos.");
    }

    const tokenRows = await tokensResponse.json();
    const tokens: string[] = tokenRows
      .map((row: { token: string }) => row.token)
      .filter((token: string) => typeof token === "string" && token.length > 0);

    if (tokens.length === 0) {
      return jsonResponse({
        success: false,
        message: "El usuario no tiene dispositivos registrados.",
        sent: 0,
      });
    }

    // Obtiene credenciales de Firebase desde Supabase Secrets y firma el token OAuth2
    const serviceAccount = JSON.parse(atob(serviceAccountBase64));
    const accessToken = await getFirebaseAccessToken(serviceAccount);
    const projectId = serviceAccount.project_id;

    if (!projectId) {
      throw new Error("El proyecto de Firebase no está configurado.");
    }

    // Envía la notificación push vía FCM HTTP v1 a cada dispositivo activo del usuario
    let sent = 0;
    let failed = 0;

    for (const token of tokens) {
      const fcmResponse = await fetch(
        `https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token,
              notification: {
                title,
                body: messageBody,
              },
              data: fcmData,
              android: {
                priority: "high",
                notification: {
                  channel_id: "ecoruta_notifications",
                },
              },
            },
          }),
        },
      );

      if (fcmResponse.ok) {
        sent++;
      } else {
        failed++;
        const errorDetails = await fcmResponse.text();
        console.error(`Firebase rechazó un envío: ${fcmResponse.status}`, errorDetails);
      }
    }

    return jsonResponse({
      success: failed === 0,
      sent,
      failed,
      total: tokens.length,
    });
  } catch (error) {
    console.error(
      "Error en send-push-notification:",
      error instanceof Error ? error.message : "Error desconocido",
    );

    return jsonResponse({
      error: "No fue posible enviar la notificación.",
    }, 500);
  }
});
