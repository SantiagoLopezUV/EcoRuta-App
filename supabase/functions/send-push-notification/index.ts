
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, x-client-info, apikey, content-type",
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
    const serviceAccountBase64 = Deno.env.get(
      "FIREBASE_SERVICE_ACCOUNT_BASE64",
    );

    if (!supabaseUrl || !supabaseAnonKey || !serviceAccountBase64) {
      throw new Error("Falta configuración del servidor.");
    }

    // 1. Validar sesión de Supabase.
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

    // 2. Validar el contenido de la solicitud.
    const body = await req.json();
    const title = typeof body.title === "string" ? body.title.trim() : "";
    const messageBody = typeof body.body === "string"
      ? body.body.trim()
      : "";

    if (
      !title || !messageBody ||
      title.length > 100 ||
      messageBody.length > 500
    ) {
      return jsonResponse({
        error: "Título o mensaje inválido.",
      }, 400);
    }

    // 3. Consultar únicamente los tokens del usuario autenticado.
    const tokenUrl = new URL(`${supabaseUrl}/rest/v1/user_fcm_tokens`);
    tokenUrl.searchParams.set("select", "token");
    tokenUrl.searchParams.set("profile_id", `eq.${user.id}`);

    const tokensResponse = await fetch(tokenUrl, {
      headers: {
        apikey: supabaseAnonKey,
        Authorization: authorization,
      },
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

    // 4. Obtener credenciales de Firebase desde Supabase Secrets.
    const serviceAccount = JSON.parse(
      atob(serviceAccountBase64),
    );

    const accessToken = await getFirebaseAccessToken(serviceAccount);
    const projectId = serviceAccount.project_id;

    if (!projectId) {
      throw new Error("El proyecto de Firebase no está configurado.");
    }

    // 5. Enviar la notificación a cada dispositivo.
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
              data: {
                type: "sistema",
              },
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
        // No registrar tokens ni credenciales en los logs.
        const errorDetails = await fcmResponse.text();
        console.error(`Firebase rechazó un envío: ${fcmResponse.status}`, errorDetails);
        //console.error("Firebase rechazó un envío:", fcmResponse.status);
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
