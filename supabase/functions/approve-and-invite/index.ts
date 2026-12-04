//Edge Function administrativa para aprobar/rechazar recicladores y comercios e invitar operadores
// Valida el JWT del usuario autenticado, verifica permisos por rol/empresa y envía credenciales provisionales por correo
import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";
import nodemailer from "npm:nodemailer@6.9.10";

type ActionType =
  | "approve_recycler"
  | "reject_recycler"
  | "approve_business"
  | "reject_business"
  | "invite_operator";

interface RequestBody {
  action: ActionType;
  profile_id?: string;
  rejection_reason?: string;
  rotate_password?: boolean;
  send_email?: boolean;
  // Campos para invite_operator
  email?: string;
  full_name?: string;
  document_id?: string;
  phone?: string;
  company_id?: string;
  operator_type?: "administrador_empresa" | "despachador" | "chofer";
  vehicle_plate?: string;
  role_code?: "operator" | "company_admin";
}

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const jsonHeaders = {
  ...corsHeaders,
  "Content-Type": "application/json",
  Connection: "keep-alive",
};

function jsonResponse(payload: unknown, status = 200): Response {
  return new Response(JSON.stringify(payload), { status, headers: jsonHeaders });
}

function escapeHtml(value: string): string {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

// Genera una clave provisional segura que cumple longitud >= 8 con letras y números
function generateTempPassword(): string {
  const letters = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
  const digits = "23456789";
  const bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  let part = "";
  for (let i = 0; i < 6; i++) {
    part += letters[bytes[i] % letters.length];
  }
  for (let i = 6; i < 8; i++) {
    part += digits[bytes[i] % digits.length];
  }
  return `Eco_${part}`;
}

function buildEcoRutaEmailHtml(params: {
  title: string;
  greetingName: string;
  bodyHtml: string;
  email?: string;
  tempPassword?: string | null;
  footerNote?: string;
}): string {
  const safeTitle = escapeHtml(params.title);
  const safeName = escapeHtml(params.greetingName);
  const credentialsBlock =
    params.email && params.tempPassword
      ? `
      <table border="0" cellpadding="0" cellspacing="0" width="100%" style="margin: 0 0 24px 0; background-color: #ecfdf5; border: 1px solid #a7f3d0; border-radius: 12px;">
        <tr>
          <td style="padding: 18px 20px;">
            <p style="color: #065f46; font-size: 12px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.4px; margin: 0 0 10px 0;">
              Tus credenciales provisionales
            </p>
            <p style="color: #1f2937; font-size: 14px; line-height: 22px; margin: 0 0 6px 0;">
              <strong>Usuario:</strong> ${escapeHtml(params.email)}
            </p>
            <p style="color: #1f2937; font-size: 14px; line-height: 22px; margin: 0 0 10px 0;">
              <strong>Contraseña provisional:</strong>
              <span style="display: inline-block; background-color: #ffffff; border: 1px solid #6ee7b7; border-radius: 6px; padding: 2px 8px; font-family: Consolas, monospace; font-weight: 700; color: #047857;">
                ${escapeHtml(params.tempPassword)}
              </span>
            </p>
            <p style="color: #065f46; font-size: 12px; line-height: 18px; margin: 0;">
              Por seguridad, la plataforma te pedirá cambiar esta contraseña en tu primer inicio de sesión.
            </p>
          </td>
        </tr>
      </table>`
      : "";

  const note = params.footerNote
    ? `<p style="color: #6b7280; font-size: 13px; line-height: 20px; margin: 0; border-top: 1px solid #e5e7eb; padding-top: 20px;">${params.footerNote}</p>`
    : "";

  return `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${safeTitle} · EcoRuta</title>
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
              <h2 style="color: #1f2937; margin: 0 0 16px 0; font-size: 20px; font-weight: 600;">¡Hola, ${safeName}! ${safeTitle}</h2>
              <p style="color: #4b5563; font-size: 15px; line-height: 24px; margin: 0 0 22px 0;">
                ${params.bodyHtml}
              </p>
              ${credentialsBlock}
              ${note}
            </td>
          </tr>
          <tr>
            <td align="center" style="background-color: #f9fafb; padding: 20px; border-top: 1px solid #f3f4f6;">
              <p style="color: #9ca3af; font-size: 12px; margin: 0;">Universidad del Valle — Proyecto EcoRuta Tuluá</p>
              <p style="color: #9ca3af; font-size: 11px; margin: 4px 0 0 0;">Si no reconoces esta actividad, puedes ignorar este correo.</p>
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
async function deliverEmail(params: {
  to: string;
  subject: string;
  html: string;
}): Promise<{ provider: string; id: string }> {
  const gmailUser = Deno.env.get("GMAIL_USER")?.trim();
  const gmailAppPassword = Deno.env.get("GMAIL_APP_PASSWORD")?.replace(/\s+/g, "");

  if (gmailUser && gmailAppPassword) {
    const transporter = nodemailer.createTransport({
      host: "smtp.gmail.com",
      port: 465,
      secure: true,
      auth: { user: gmailUser, pass: gmailAppPassword },
    });
    const info = await transporter.sendMail({
      from: `"EcoRuta" <${gmailUser}>`,
      to: params.to,
      subject: params.subject,
      html: params.html,
    });
    return { provider: "gmail_smtp", id: info.messageId };
  }

  const resendApiKey = Deno.env.get("RESEND_API_KEY")?.trim();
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
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") {
    return jsonResponse({ error: "Method not allowed" }, 405);
  }

  const authHeader = req.headers.get("Authorization");
  if (!authHeader?.startsWith("Bearer ")) {
    return jsonResponse({ error: "Missing Authorization Bearer token" }, 401);
  }
  const jwt = authHeader.slice("Bearer ".length).trim();

  const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const supabase = createClient(supabaseUrl, serviceRoleKey);

  // Verifica la identidad del usuario que invoca la función con su JWT real
  const {
    data: { user: actor },
    error: authError,
  } = await supabase.auth.getUser(jwt);
  if (authError || !actor) {
    return jsonResponse({ error: "Invalid or expired JWT" }, 401);
  }

  let body: RequestBody;
  try {
    body = await req.json();
  } catch {
    return jsonResponse({ error: "Invalid JSON payload" }, 400);
  }

  const { data: actorProfile } = await supabase
    .from("profiles")
    .select("id, role_code")
    .eq("id", actor.id)
    .maybeSingle();

  const isAdmin = actorProfile?.role_code === "admin";

  // 1. Aprobación o rechazo de reciclador (ECO-884 / ECO-885)
  if (body.action === "approve_recycler" || body.action === "reject_recycler") {
    const targetId = body.profile_id?.trim();
    if (!targetId) return jsonResponse({ error: "profile_id is required" }, 400);

    const decision = body.action === "approve_recycler" ? "aprobado" : "rechazado";
    const reason = body.rejection_reason?.trim() || null;
    if (decision === "rechazado" && !reason) {
      return jsonResponse({ error: "rejection_reason is required when rejecting" }, 400);
    }

    const { data: recycler } = await supabase
      .from("recyclers")
      .select("profile_id, company_id, status")
      .eq("profile_id", targetId)
      .maybeSingle();
    if (!recycler) return jsonResponse({ error: "Recycler application not found" }, 404);

    // Valida permisos según modalidad del reciclador
    let authorized = isAdmin;
    if (!authorized && recycler.company_id) {
      const [{ data: owned }, { data: op }] = await Promise.all([
        supabase
          .from("companies")
          .select("id")
          .eq("id", recycler.company_id)
          .eq("owner_profile_id", actor.id)
          .maybeSingle(),
        supabase
          .from("operators")
          .select("profile_id")
          .eq("company_id", recycler.company_id)
          .eq("profile_id", actor.id)
          .maybeSingle(),
      ]);
      authorized = Boolean(owned || op);
    } else if (!authorized) {
      const { data: op } = await supabase
        .from("operators")
        .select("profile_id")
        .eq("profile_id", actor.id)
        .in("operator_type", ["administrador_empresa", "despachador"])
        .maybeSingle();
      authorized = Boolean(op);
    }
    if (!authorized) {
      return jsonResponse({ error: "Forbidden: insufficient permissions for this recycler" }, 403);
    }

    const { data: profile } = await supabase
      .from("profiles")
      .select("id, full_name, email, document_id")
      .eq("id", targetId)
      .maybeSingle();
    if (!profile?.email) return jsonResponse({ error: "Target profile not found" }, 404);

    let companyName: string | null = null;
    if (recycler.company_id) {
      const { data: comp } = await supabase
        .from("companies")
        .select("name")
        .eq("id", recycler.company_id)
        .maybeSingle();
      companyName = comp?.name ?? null;
    }

    const { error: updateError } = await supabase
      .from("recyclers")
      .update({
        status: decision,
        rejection_reason: decision === "rechazado" ? reason : null,
        reviewed_by: actor.id,
        reviewed_at: new Date().toISOString(),
      })
      .eq("profile_id", targetId);
    if (updateError) return jsonResponse({ error: updateError.message }, 500);

    let tempPassword: string | null = null;
    if (decision === "aprobado") {
      await supabase
        .from("user_roles")
        .upsert({ profile_id: targetId, role_code: "recycler" }, { onConflict: "profile_id,role_code" });

      const { data: hasCitizen } = await supabase
        .from("citizens")
        .select("profile_id")
        .eq("profile_id", targetId)
        .maybeSingle();

      if (body.rotate_password) {
        tempPassword = generateTempPassword();
        await supabase.auth.admin.updateUserById(targetId, {
          password: tempPassword,
          email_confirm: true,
        });
        await supabase
          .from("profiles")
          .update({
            must_change_password: true,
            ...(hasCitizen ? {} : { role_code: "recycler", active_role: "recycler" }),
          })
          .eq("id", targetId);
      } else {
        tempPassword = profile.document_id ? `EcoRuta_${profile.document_id.trim()}` : null;
        await supabase.auth.admin.updateUserById(targetId, { email_confirm: true });
        if (!hasCitizen) {
          await supabase
            .from("profiles")
            .update({ role_code: "recycler", active_role: "recycler" })
            .eq("id", targetId);
        }
      }
    }

    let emailResult: { provider: string; id: string } | null = null;
    const shouldSendEmail = body.send_email ?? true;
    if (shouldSendEmail) {
      try {
        const subject =
          decision === "aprobado"
            ? companyName
              ? `¡Tu vinculación con ${companyName} fue aprobada! · EcoRuta`
              : "¡Tu perfil de reciclador fue aprobado! · EcoRuta"
            : "Actualización sobre tu solicitud de reciclador · EcoRuta";

        const html =
          decision === "aprobado"
            ? buildEcoRutaEmailHtml({
                title: "Tu perfil fue aprobado",
                greetingName: profile.full_name || "Reciclador",
                bodyHtml: companyName
                  ? `La empresa <strong>${escapeHtml(companyName)}</strong> aprobó tu vinculación como reciclador en EcoRuta.`
                  : "Tu solicitud como <strong>reciclador independiente</strong> en EcoRuta fue aprobada.",
                email: profile.email,
                tempPassword,
                footerNote: "Abre la aplicación <strong>EcoRuta</strong> en tu celular e inicia sesión con tus credenciales.",
              })
            : buildEcoRutaEmailHtml({
                title: "Solicitud no aprobada",
                greetingName: profile.full_name || "Reciclador",
                bodyHtml: `Tu solicitud como reciclador no fue aprobada en esta revisión.<br><br><strong>Motivo:</strong> ${escapeHtml(reason!)}`,
              });

        emailResult = await deliverEmail({ to: profile.email, subject, html });
      } catch (err) {
        return jsonResponse(
          {
            success: true,
            status: decision,
            profile_id: targetId,
            email_sent: false,
            email_error: err instanceof Error ? err.message : String(err),
          },
          200,
        );
      }
    }

    return jsonResponse({
      success: true,
      profile_id: targetId,
      status: decision,
      company_name: companyName,
      email_sent: Boolean(emailResult),
      email_provider: emailResult?.provider ?? null,
    });
  }

  // 2. Verificación administrativa de comercios aliados (ECO-897 / ECO-885)
  if (body.action === "approve_business" || body.action === "reject_business") {
    if (!isAdmin) {
      return jsonResponse({ error: "Forbidden: only EcoRuta admin can verify businesses" }, 403);
    }

    const targetId = body.profile_id?.trim();
    if (!targetId) return jsonResponse({ error: "profile_id is required" }, 400);

    const decision = body.action === "approve_business" ? "aprobado" : "rechazado";
    const reason = body.rejection_reason?.trim() || null;
    if (decision === "rechazado" && !reason) {
      return jsonResponse({ error: "rejection_reason is required when rejecting" }, 400);
    }

    const { data: business } = await supabase
      .from("businesses")
      .select("profile_id, business_name, status")
      .eq("profile_id", targetId)
      .maybeSingle();
    if (!business) return jsonResponse({ error: "Business application not found" }, 404);

    const { data: profile } = await supabase
      .from("profiles")
      .select("id, full_name, email, document_id")
      .eq("id", targetId)
      .maybeSingle();
    if (!profile?.email) return jsonResponse({ error: "Target profile not found" }, 404);

    const { error: updateError } = await supabase
      .from("businesses")
      .update({
        status: decision,
        rejection_reason: decision === "rechazado" ? reason : null,
        reviewed_by: actor.id,
        reviewed_at: new Date().toISOString(),
      })
      .eq("profile_id", targetId);
    if (updateError) return jsonResponse({ error: updateError.message }, 500);

    let tempPassword: string | null = null;
    if (decision === "aprobado") {
      await supabase
        .from("user_roles")
        .upsert({ profile_id: targetId, role_code: "business" }, { onConflict: "profile_id,role_code" });

      const { data: hasCitizen } = await supabase
        .from("citizens")
        .select("profile_id")
        .eq("profile_id", targetId)
        .maybeSingle();

      if (body.rotate_password) {
        tempPassword = generateTempPassword();
        await supabase.auth.admin.updateUserById(targetId, {
          password: tempPassword,
          email_confirm: true,
        });
      } else {
        tempPassword = profile.document_id ? `EcoRuta_${profile.document_id.trim()}` : null;
        await supabase.auth.admin.updateUserById(targetId, { email_confirm: true });
      }

      if (!hasCitizen) {
        await supabase
          .from("profiles")
          .update({ role_code: "business", active_role: "business" })
          .eq("id", targetId);
      }
    }

    await supabase.from("notifications").insert({
      profile_id: targetId,
      title: decision === "aprobado" ? "Comercio aliado aprobado" : "Solicitud de comercio no aprobada",
      body:
        decision === "aprobado"
          ? `Tu comercio ${business.business_name} fue aprobado en EcoRuta.`
          : `Tu comercio ${business.business_name} no fue aprobado. Motivo: ${reason}`,
      type: "sistema",
      data: { business_profile_id: targetId, status: decision, rejection_reason: reason },
    });

    let emailResult: { provider: string; id: string } | null = null;
    if (body.send_email ?? true) {
      try {
        const subject =
          decision === "aprobado"
            ? `¡Tu comercio ${business.business_name} fue aprobado! · EcoRuta`
            : `Actualización sobre tu comercio ${business.business_name} · EcoRuta`;
        const html =
          decision === "aprobado"
            ? buildEcoRutaEmailHtml({
                title: "Tu comercio fue aprobado",
                greetingName: profile.full_name || business.business_name,
                bodyHtml: `El comercio <strong>${escapeHtml(business.business_name)}</strong> ha sido verificado y aprobado como comercio aliado de EcoRuta.`,
                email: profile.email,
                tempPassword,
                footerNote: "Ya puedes ingresar al Panel de Comercio para crear y validar cupones.",
              })
            : buildEcoRutaEmailHtml({
                title: "Solicitud de comercio no aprobada",
                greetingName: profile.full_name || business.business_name,
                bodyHtml: `La verificación del comercio <strong>${escapeHtml(business.business_name)}</strong> no fue aprobada.<br><br><strong>Motivo:</strong> ${escapeHtml(reason!)}`,
              });
        emailResult = await deliverEmail({ to: profile.email, subject, html });
      } catch (err) {
        return jsonResponse({
          success: true,
          profile_id: targetId,
          status: decision,
          email_sent: false,
          email_error: err instanceof Error ? err.message : String(err),
        });
      }
    }

    return jsonResponse({
      success: true,
      profile_id: targetId,
      business_name: business.business_name,
      status: decision,
      email_sent: Boolean(emailResult),
      email_provider: emailResult?.provider ?? null,
    });
  }

  // 3. Invitación y aprovisionamiento de operador por política invite-only (ECO-872 / ECO-885)
  if (body.action === "invite_operator") {
    const email = body.email?.trim().toLowerCase();
    const companyId = body.company_id?.trim();
    const operatorType = body.operator_type ?? "despachador";
    const roleCode = body.role_code ?? "operator";

    if (!email || !email.includes("@")) return jsonResponse({ error: "Valid email is required" }, 400);
    if (!companyId) return jsonResponse({ error: "company_id is required" }, 400);

    let authorized = isAdmin;
    if (!authorized) {
      const { data: owned } = await supabase
        .from("companies")
        .select("id")
        .eq("id", companyId)
        .eq("owner_profile_id", actor.id)
        .maybeSingle();
      authorized = Boolean(owned);
    }
    if (!authorized) {
      return jsonResponse({ error: "Forbidden: only admin or company owner can invite operators" }, 403);
    }

    const { data: company } = await supabase
      .from("companies")
      .select("id, name, is_active")
      .eq("id", companyId)
      .maybeSingle();
    if (!company || !company.is_active) {
      return jsonResponse({ error: "Company not found or inactive" }, 404);
    }

    // Revoca invitaciones pendientes previas para este correo y registra la invitación oficial
    await supabase
      .from("operator_invitations")
      .update({ status: "revocada" })
      .ilike("email", email)
      .eq("status", "pendiente");

    const { data: invitation, error: invError } = await supabase
      .from("operator_invitations")
      .insert({
        email,
        full_name: body.full_name?.trim() || null,
        document_id: body.document_id?.trim() || null,
        phone: body.phone?.trim() || null,
        company_id: companyId,
        operator_type: operatorType,
        vehicle_plate: body.vehicle_plate?.trim() || null,
        role_code: roleCode,
        invited_by: actor.id,
        status: "pendiente",
      })
      .select("id")
      .single();
    if (invError) return jsonResponse({ error: invError.message }, 500);

    const tempPassword = generateTempPassword();
    const { data: created, error: createError } = await supabase.auth.admin.createUser({
      email,
      password: tempPassword,
      email_confirm: true,
      user_metadata: {
        role_code: roleCode,
        full_name: body.full_name?.trim() || email.split("@")[0],
        document_id: body.document_id?.trim() || null,
        phone: body.phone?.trim() || null,
        company_id: companyId,
        operator_type: operatorType,
        vehicle_plate: body.vehicle_plate?.trim() || null,
        must_change_password: true,
      },
    });
    if (createError || !created.user) {
      return jsonResponse({ error: createError?.message ?? "Failed to create operator account" }, 400);
    }

    const roleLabel =
      operatorType === "chofer"
        ? "chofer"
        : operatorType === "administrador_empresa"
          ? "administrador de empresa"
          : "despachador";

    let emailResult: { provider: string; id: string } | null = null;
    if (body.send_email ?? true) {
      try {
        const html = buildEcoRutaEmailHtml({
          title: "Has sido invitado a EcoRuta",
          greetingName: body.full_name?.trim() || "Operador",
          bodyHtml: `La empresa <strong>${escapeHtml(company.name)}</strong> te ha registrado como <strong>${roleLabel}</strong> en la plataforma EcoRuta.`,
          email,
          tempPassword,
          footerNote:
            operatorType === "chofer"
              ? "Inicia sesión desde la aplicación móvil de <strong>EcoRuta</strong> para ver tus rutas y órdenes."
              : "Inicia sesión desde el panel operativo web de <strong>EcoRuta</strong> con tus credenciales provisionales.",
        });
        emailResult = await deliverEmail({
          to: email,
          subject: `Invitación operativa de ${company.name} · EcoRuta`,
          html,
        });
      } catch (err) {
        return jsonResponse({
          success: true,
          invitation_id: invitation.id,
          user_id: created.user.id,
          email,
          email_sent: false,
          email_error: err instanceof Error ? err.message : String(err),
        });
      }
    }

    return jsonResponse({
      success: true,
      invitation_id: invitation.id,
      user_id: created.user.id,
      email,
      company_name: company.name,
      operator_type: operatorType,
      email_sent: Boolean(emailResult),
      email_provider: emailResult?.provider ?? null,
    });
  }

  return jsonResponse({ error: `Unsupported action: ${body.action}` }, 400);
});
