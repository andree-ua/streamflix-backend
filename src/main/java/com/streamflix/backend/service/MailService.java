package com.streamflix.backend.service;

import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.model.CreateEmailOptions;
import com.resend.services.emails.model.CreateEmailResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Correo transaccional via API HTTP de Resend (no SMTP: Render bloquea
 * los puertos SMTP).
 *
 * Si RESEND_API_KEY no esta configurada (placeholder "re_placeholder"),
 * el envio se omite con un WARN para no romper el flujo de aprobacion en
 * desarrollo. En Render basta con definir la variable real.
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final Resend resend;
    private final boolean apiKeyConfigured;
    private final String from;
    private final String frontendUrl;

    public MailService(
            @Value("${resend.api.key:re_placeholder}") String apiKey,
            @Value("${resend.from:onboarding@resend.dev}") String from,
            @Value("${app.frontend.url:http://1701961.jeracorp.es}") String frontendUrl) {

        this.apiKeyConfigured = apiKey != null
            && !apiKey.isBlank()
            && !"re_placeholder".equals(apiKey);
        this.resend = apiKeyConfigured ? new Resend(apiKey) : null;
        this.from = from;
        this.frontendUrl = stripTrailingSlash(frontendUrl);
    }

    /**
     * Envia el correo HTML oscuro con el enlace de setup-password.
     *
     * @param to    email del usuario aprobado
     * @param name  nombre para personalizar el saludo
     * @param token UUID de activacion (se incrusta en la URL)
     */
    public void sendActivationEmail(String to, String name, String token) {
        String setupUrl = frontendUrl + "/setup-password?token=" + token;
        String html = buildActivationEmailHtml(name, setupUrl);

        if (!apiKeyConfigured) {
            log.warn("RESEND_API_KEY no configurada (placeholder); se omite el correo de activación a {}", to);
            return;
        }

        CreateEmailOptions params = CreateEmailOptions.builder()
            .from(from)
            .to(to)
            .subject("Activa tu cuenta de Lumière")
            .html(html)
            .build();

        try {
            CreateEmailResponse response = resend.emails().send(params);
            log.info("Correo de activación enviado a {} (resend id={})", to, response.getId());
        } catch (ResendException ex) {
            log.error("Resend rechazó el envío a {}: {}", to, ex.getMessage());
            throw new IllegalStateException("No se pudo enviar el correo de activación", ex);
        }
    }

    /**
     * Envía la contraseña temporal generada al aprobar la cuenta.
     * El Admin también la ve en pantalla; el correo es una comodidad.
     */
    public void sendTemporaryPasswordEmail(
            String to, String name, String temporaryPassword, LocalDateTime expirationDate) {

        if (!apiKeyConfigured) {
            log.warn("RESEND_API_KEY no configurada (placeholder); se omite la clave temporal a {}", to);
            return;
        }

        String safeName = escapeHtml(name == null || name.isBlank() ? "hola" : name);
        String safePassword = escapeHtml(temporaryPassword);
        String expiry = expirationDate == null
            ? "30 días"
            : expirationDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));

        String html = """
            <!DOCTYPE html>
            <html lang="es">
            <body style="margin:0;padding:0;background-color:#0a0a0a;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#ffffff;">
              <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="padding:40px 16px;">
                <tr><td align="center">
                  <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:520px;background-color:#111111;border:1px solid #262626;border-radius:16px;padding:40px;">
                    <tr><td>
                      <p style="margin:0 0 24px;font-size:12px;letter-spacing:3px;text-transform:uppercase;color:#a1a1aa;">LUMIÈRE</p>
                      <h1 style="margin:0 0 16px;font-size:26px;font-weight:600;color:#ffffff;">Tu acceso está listo</h1>
                      <p style="margin:0 0 20px;font-size:15px;line-height:1.6;color:#d4d4d8;">Hola {{name}}, tu pago fue aprobado. Esta es tu contraseña temporal:</p>
                      <p style="margin:0 0 20px;padding:14px 18px;background-color:#0a0a0a;border:1px dashed #52525b;border-radius:10px;font-size:20px;letter-spacing:2px;color:#ffffff;">{{password}}</p>
                      <p style="margin:0 0 8px;font-size:14px;line-height:1.6;color:#d4d4d8;">Al entrar, Lumière te pedirá cambiarla antes de elegir tu perfil.</p>
                      <p style="margin:0 0 24px;font-size:13px;line-height:1.6;color:#a1a1aa;">Membresía válida hasta: {{expiry}}</p>
                      <p style="margin:0;font-size:12px;color:#71717a;">Si no solicitaste este acceso, ignora este correo.</p>
                    </td></tr>
                  </table>
                </td></tr>
              </table>
            </body>
            </html>
            """
            .replace("{{name}}", safeName)
            .replace("{{password}}", safePassword)
            .replace("{{expiry}}", expiry);

        try {
            CreateEmailResponse response = resend.emails().send(CreateEmailOptions.builder()
                .from(from)
                .to(to)
                .subject("Tu acceso temporal a Lumière")
                .html(html)
                .build());
            log.info("Clave temporal enviada a {} (resend id={})", to, response.getId());
        } catch (ResendException ex) {
            log.error("Resend rechazó el envío a {}: {}", to, ex.getMessage());
        }
    }

    private String buildActivationEmailHtml(String name, String setupUrl) {
        String safeName = escapeHtml(name == null || name.isBlank() ? "hola" : name);

        return """
            <!DOCTYPE html>
            <html lang="es">
            <head>
              <meta charset="UTF-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <title>Activa tu cuenta</title>
            </head>
            <body style="margin:0;padding:0;background-color:#0a0a0a;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#ffffff;">
              <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background-color:#0a0a0a;padding:40px 16px;">
                <tr>
                  <td align="center">
                    <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:520px;background-color:#111111;border:1px solid #262626;border-radius:16px;padding:40px;">
                      <tr>
                        <td>
                          <p style="margin:0 0 24px;font-size:12px;letter-spacing:3px;text-transform:uppercase;color:#a1a1aa;">LUMIÈRE</p>
                          <h1 style="margin:0 0 16px;font-size:26px;line-height:1.3;font-weight:600;color:#ffffff;">Tu acceso está listo</h1>
                          <p style="margin:0 0 8px;font-size:15px;line-height:1.6;color:#d4d4d8;">Hola {{name}},</p>
                          <p style="margin:0 0 28px;font-size:15px;line-height:1.6;color:#d4d4d8;">Tu cuenta ha sido aprobada. Define tu contraseña para empezar a usar Lumière.</p>
                          <table role="presentation" cellpadding="0" cellspacing="0" style="margin:0 0 28px;">
                            <tr>
                              <td style="border-radius:999px;background-color:#ffffff;">
                                <a href="{{url}}" style="display:inline-block;padding:14px 28px;font-size:14px;font-weight:600;color:#0a0a0a;text-decoration:none;border-radius:999px;">Definir contraseña</a>
                              </td>
                            </tr>
                          </table>
                          <p style="margin:0 0 8px;font-size:13px;line-height:1.6;color:#a1a1aa;">Este enlace caduca en 24 horas y solo puede usarse una vez.</p>
                          <p style="margin:0 0 8px;font-size:13px;line-height:1.6;color:#a1a1aa;">Si el botón no funciona, copia este enlace:</p>
                          <p style="margin:0 0 24px;font-size:12px;line-height:1.6;color:#d4d4d8;word-break:break-all;">{{url}}</p>
                          <hr style="border:none;border-top:1px solid #262626;margin:0 0 20px;">
                          <p style="margin:0;font-size:12px;line-height:1.6;color:#71717a;">Si no esperabas este correo, puedes ignorarlo.</p>
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """
            .replace("{{name}}", safeName)
            .replace("{{url}}", setupUrl);
    }

    private static String stripTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        return url.replaceAll("/+$", "");
    }

    private static String escapeHtml(String value) {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }
}
