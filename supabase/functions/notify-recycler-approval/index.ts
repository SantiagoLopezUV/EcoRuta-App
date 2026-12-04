// Edge Function que envía el correo de aprobación (Gmail SMTP o Resend) cuando un reciclador cambia a 'aprobado'
import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
import nodemailer from "npm:nodemailer@6.9.10";

interface WebhookPayload {
  type?: string;
  table?: string;
  record?: RecyclerRecord;
  old_record?: RecyclerRecord | null;
  profile_id?: string;
}

interface RecyclerRecord {
  profile_id: string;
  status: string;
  company_id?: string | null;
}

const jsonHeaders = {
  "Content-Type": "application/json",
  Connection: "keep-alive",
};

function escapeHtml(value: string): string {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function buildApprovalEmailHtml(params: {
  fullName: string;
  email: string;
  tempPassword: string | null;
  companyName: string | null;
}): string {
  const safeName = escapeHtml(params.fullName);
  const safeEmail = escapeHtml(params.email);
  const safeCompany = params.companyName ? escapeHtml(params.companyName) : null;
  const safePassword = params.tempPassword ? escapeHtml(params.tempPassword) : null;

  const approvalLine = safeCompany
    ? `La empresa <strong>${safeCompany}</strong> ha aprobado tu vinculación como reciclador en EcoRuta.`
    : `Tu solicitud como <strong>reciclador independiente</strong> en EcoRuta ha sido aprobada.`;

  const credentialsBlock = safePassword
    ? `
      <table border="0" cellpadding="0" cellspacing="0" width="100%" style="margin: 0 0 24px 0; background-color: #ecfdf5; border: 1px solid #a7f3d0; border-radius: 12px;">
        <tr>
          <td style="padding: 18px 20px;">
            <p style="color: #065f46; font-size: 12px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.4px; margin: 0 0 10px 0;">
              Tus credenciales provisionales
            </p>
            <p style="color: #1f2937; font-size: 14px; line-height: 22px; margin: 0 0 6px 0;">
              <strong>Usuario:</strong> ${safeEmail}
            </p>
            <p style="color: #1f2937; font-size: 14px; line-height: 22px; margin: 0 0 10px 0;">
              <strong>Contraseña provisional:</strong>
              <span style="display: inline-block; background-color: #ffffff; border: 1px solid #6ee7b7; border-radius: 6px; padding: 2px 8px; font-family: Consolas, monospace; font-weight: 700; color: #047857;">
                ${safePassword}
              </span>
            </p>
            <p style="color: #065f46; font-size: 12px; line-height: 18px; margin: 0;">
              Por seguridad, la aplicación te pedirá cambiar esta contraseña en tu primer inicio de sesión.
            </p>
          </td>
        </tr>
      </table>`
    : "";

  return `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Perfil de reciclador aprobado · EcoRuta</title>
</head>
<body style="margin: 0; padding: 0; background-color: #f3f4f6; font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif;">
  <table border="0" cellpadding="0" cellspacing="0" width="100%" style="table-layout: fixed;">
    <tr>
      <td align="center" style="padding: 40px 15px;">
        <table border="0" cellpadding="0" cellspacing="0" width="100%" style="max-width: 580px; background-color: #ffffff; border-radius: 16px; overflow: hidden; box-shadow: 0 4px 20px rgba(0,0,0,0.06);">
          <tr>
            <td align="center" style="background: linear-gradient(135deg, #059669 0%, #10b981 100%); padding: 35px 20px;">
              <h1 style="color: #ffffff; margin: 0; font-size: 26px; font-weight: 700; letter-spacing: -0.5px;">EcoRuta</h1>
              <p style="color: #d1fae5; margin: 8px 0 0 0; font-size: 14px;">Gestión Inteligente y Sostenible de Residuos</p>
            </td>
          </tr>
          <tr>
            <td style="padding: 35px 30px;">
              <h2 style="color: #1f2937; margin: 0 0 16px 0; font-size: 20px; font-weight: 600;">¡Hola, ${safeName}! Tu perfil fue aprobado</h2>
              <p style="color: #4b5563; font-size: 15px; line-height: 24px; margin: 0 0 22px 0;">
                ${approvalLine} Ya puedes iniciar sesión en la aplicación móvil de EcoRuta para consultar entregas cercanas y gestionar tus recolecciones.
              </p>
              ${credentialsBlock}
              <p style="color: #6b7280; font-size: 13px; line-height: 20px; margin: 0; border-top: 1px solid #e5e7eb; padding-top: 20px;">
                Abre la aplicación <strong>EcoRuta</strong> en tu celular e ingresa con tu correo electrónico y contraseña provisional.
              </p>
            </td>
          </tr>
          <tr>
            <td align="center" style="background-color: #f9fafb; padding: 20px; border-top: 1px solid #f3f4f6;">
              <p style="color: #9ca3af; font-size: 12px; margin: 0;">Universidad del Valle — Proyecto EcoRuta Tuluá</p>
              <p style="color: #9ca3af; font-size: 11px; margin: 4px 0 0 0;">Si no solicitaste este registro, puedes ignorar este correo con tranquilidad.</p>
            </td>
          </tr>
        </table>
      </td>
    </tr>
  </table>
</body>
</html>`;
}

// Envía el correo mediante Gmail SMTP si está configurado, o usa Resend HTTP como respaldo
async function sendApprovalEmail(params: {
  to: string;
  subject: string;
  html: string;
}): Promise<{ provider: string; id: string }> {
  const gmailUser = Deno.env.get("GMAIL_USER");
  const gmailAppPassword = Deno.env.get("GMAIL_APP_PASSWORD");

  if (gmailUser && gmailAppPassword) {
    const transporter = nodemailer.createTransport({
      host: "smtp.gmail.com",
      port: 465,
      secure: true,
      auth: {
        user: gmailUser,
        pass: gmailAppPassword,
      },
    });
    const info = await transporter.sendMail({
      from: `"EcoRuta" <${gmailUser}>`,
      to: params.to,
      subject: params.subject,
      html: params.html,
    });
    return { provider: "gmail_smtp", id: info.messageId };
  }

  const resendApiKey = Deno.env.get("RESEND_API_KEY");
  if (resendApiKey) {
    const fromEmail = Deno.env.get("RESEND_FROM_EMAIL") ?? "EcoRuta <onboarding@resend.dev>";
    const response = await fetch("https://api.resend.com/emails", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${resendApiKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        from: fromEmail,
        to: [params.to],
        subject: params.subject,
        html: params.html,
      }),
    });
    const body = await response.json();
    if (!response.ok) {
      throw new Error(`Resend API error (${response.status}): ${JSON.stringify(body)}`);
    }
    return { provider: "resend", id: body.id ?? "sent" };
  }

  throw new Error("Configure GMAIL_USER + GMAIL_APP_PASSWORD o RESEND_API_KEY en Edge Function Secrets");
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), {
      status: 405,
      headers: jsonHeaders,
    });
  }

  // Valida el secreto compartido configurado en el Database Webhook
  const expectedSecret = Deno.env.get("WEBHOOK_SECRET");
  if (expectedSecret && req.headers.get("x-webhook-secret") !== expectedSecret) {
    return new Response(JSON.stringify({ error: "Unauthorized" }), {
      status: 401,
      headers: jsonHeaders,
    });
  }

  let payload: WebhookPayload;
  try {
    payload = await req.json();
  } catch {
    return new Response(JSON.stringify({ error: "Invalid JSON payload" }), {
      status: 400,
      headers: jsonHeaders,
    });
  }

  // Cuando llega desde el webhook de UPDATE en recyclers, solo actúa en la transición hacia 'aprobado'
  if (payload.record) {
    const isNowApproved = payload.record.status === "aprobado";
    const wasAlreadyApproved = payload.old_record?.status === "aprobado";
    if (!isNowApproved || wasAlreadyApproved) {
      return new Response(JSON.stringify({ skipped: true, reason: "Not a transition to aprobado" }), {
        status: 200,
        headers: jsonHeaders,
      });
    }
  }

  const profileId = payload.record?.profile_id ?? payload.profile_id;
  if (!profileId) {
    return new Response(JSON.stringify({ error: "Missing profile_id" }), {
      status: 400,
      headers: jsonHeaders,
    });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const supabase = createClient(supabaseUrl, serviceRoleKey);

  const { data: profile, error: profileError } = await supabase
    .from("profiles")
    .select("id, full_name, email, document_id")
    .eq("id", profileId)
    .single();

  if (profileError || !profile?.email) {
    return new Response(
      JSON.stringify({ error: "Profile not found", details: profileError?.message }),
      { status: 404, headers: jsonHeaders },
    );
  }

  const { data: recycler } = await supabase
    .from("recyclers")
    .select("company_id, status")
    .eq("profile_id", profileId)
    .maybeSingle();

  if (recycler && recycler.status !== "aprobado") {
    return new Response(JSON.stringify({ skipped: true, reason: "Recycler is not approved" }), {
      status: 200,
      headers: jsonHeaders,
    });
  }

  let companyName: string | null = null;
  const companyId = payload.record?.company_id ?? recycler?.company_id ?? null;
  if (companyId) {
    const { data: company } = await supabase
      .from("companies")
      .select("name")
      .eq("id", companyId)
      .maybeSingle();
    companyName = company?.name ?? null;
  }

  // Garantiza que el correo quede confirmado en Supabase Auth para permitir el inicio de sesión inmediato
  await supabase.auth.admin.updateUserById(profileId, { email_confirm: true });

  const tempPassword = profile.document_id ? `EcoRuta_${profile.document_id.trim()}` : null;
  const subject = companyName
    ? `¡Tu vinculación con ${companyName} fue aprobada! · EcoRuta`
    : "¡Tu perfil de reciclador fue aprobado! · EcoRuta";
  const html = buildApprovalEmailHtml({
    fullName: profile.full_name || "Reciclador",
    email: profile.email,
    tempPassword,
    companyName,
  });

  try {
    const sent = await sendApprovalEmail({ to: profile.email, subject, html });

    // Registra además la notificación interna en la app
    await supabase.from("notifications").insert({
      profile_id: profileId,
      title: "Perfil de reciclador aprobado",
      body: companyName
        ? `${companyName} aprobó tu vinculación como reciclador en EcoRuta.`
        : "Tu solicitud de reciclador independiente fue aprobada.",
      type: "sistema",
      data: { company_id: companyId, approved: true },
    });

    return new Response(
      JSON.stringify({ success: true, email: profile.email, provider: sent.provider, id: sent.id }),
      { status: 200, headers: jsonHeaders },
    );
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    return new Response(JSON.stringify({ error: "Email delivery failed", details: message }), {
      status: 502,
      headers: jsonHeaders,
    });
  }
});
