package vn.hcmute.edu.sia.service.implement;

import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.HtmlUtils;

import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.service.EmailService;

@Service
public class BrevoEmailServiceImpl implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(BrevoEmailServiceImpl.class);
    private static final String BANNER_FILENAME = "utechatbot-otp-banner.jpg";
    private static final String BANNER_RESOURCE = "email/" + BANNER_FILENAME;

    private final RestClient client;
    private final String senderEmail;
    private final String senderName;
    private final String apiKey;
    private final String bannerUrl;
    private final String bannerBase64;

    public BrevoEmailServiceImpl(
            String baseUrl,
            String apiKey,
            String senderEmail,
            String senderName,
            int connectTimeoutMs,
            int readTimeoutMs
    ) {
        this(baseUrl, apiKey, senderEmail, senderName, connectTimeoutMs, readTimeoutMs, "");
    }

    @Autowired
    public BrevoEmailServiceImpl(
            @Value("${app.brevo.base-url:https://api.brevo.com/v3}") String baseUrl,
            @Value("${app.brevo.api-key:}") String apiKey,
            @Value("${app.brevo.sender-email:}") String senderEmail,
            @Value("${app.brevo.sender-name:UTEChatBot}") String senderName,
            @Value("${app.brevo.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${app.brevo.read-timeout-ms:5000}") int readTimeoutMs,
            @Value("${app.brevo.banner-url:}") String bannerUrl
    ) {
        this.apiKey = apiKey.strip();
        this.senderEmail = senderEmail.strip();
        this.senderName = senderName.strip();
        this.bannerUrl = bannerUrl == null ? "" : bannerUrl.strip();
        this.bannerBase64 = loadBannerBase64();

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public OtpDeliveryStatus sendOtp(String recipientEmail, String otp, OtpPurpose purpose) {
        if (apiKey.isBlank() || senderEmail.isBlank() || senderName.isBlank()) {
            log.error("Brevo sender configuration is incomplete.");
            return OtpDeliveryStatus.REJECTED;
        }

        OtpEmailCopy copy = copyFor(purpose);
        String textContent = """
                Mã xác thực %s của bạn là %s.

                Mã có hiệu lực tối đa 3 phút và chỉ dùng một lần.
                Không chia sẻ mã này. Nếu bạn không yêu cầu, hãy bỏ qua email này.
                """.formatted(copy.action(), otp);

        boolean usePublicUrl = !bannerUrl.isBlank();
        boolean attachCidBanner = !usePublicUrl && !bannerBase64.isEmpty();
        String bannerBlock = buildBannerBlock(usePublicUrl, attachCidBanner);
        String htmlContent = buildHtmlContent(otp, copy, bannerBlock);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of("name", senderName, "email", senderEmail));
        body.put("to", List.of(Map.of("email", recipientEmail)));
        body.put("subject", senderName + " - Mã xác thực " + copy.action());
        body.put("htmlContent", htmlContent);
        body.put("textContent", textContent);
        if (attachCidBanner) {
            body.put("attachment", List.of(Map.of("name", BANNER_FILENAME, "content", bannerBase64)));
        }

        try {
            return client.post()
                    .uri("/smtp/email")
                    .header("api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) -> {
                        var status = response.getStatusCode();
                        if (status.value() == HttpStatus.CREATED.value()) {
                            return OtpDeliveryStatus.ACCEPTED;
                        }
                        log.warn("Brevo OTP request returned HTTP {}", status.value());
                        if (status.is4xxClientError() && status.value() != HttpStatus.REQUEST_TIMEOUT.value()) {
                            return OtpDeliveryStatus.REJECTED;
                        }
                        return OtpDeliveryStatus.UNKNOWN;
                    });
        } catch (RestClientException exception) {
            log.warn("Brevo OTP delivery could not be confirmed.");
            return OtpDeliveryStatus.UNKNOWN;
        }
    }

    private String loadBannerBase64() {
        ClassPathResource resource = new ClassPathResource(BANNER_RESOURCE);
        if (!resource.exists()) {
            log.warn("OTP email banner resource not found at {}", BANNER_RESOURCE);
            return "";
        }
        try {
            return Base64.getEncoder().encodeToString(resource.getContentAsByteArray());
        } catch (IOException exception) {
            log.warn("Could not read OTP email banner resource {}", BANNER_RESOURCE, exception);
            return "";
        }
    }

    private String buildBannerBlock(boolean usePublicUrl, boolean attachCidBanner) {
        if (usePublicUrl || attachCidBanner) {
            String src = usePublicUrl ? HtmlUtils.htmlEscape(bannerUrl) : "cid:" + BANNER_FILENAME;
            return """
                    <img src="{{SRC}}" width="520" alt="UTEChatBot · HCMUTE" style="display:block;width:100%;max-width:520px;height:auto;border:0;background-color:#08152B;color:#F8FBFF;font-size:18px;font-weight:700;line-height:1.4;" />
                    """.strip().replace("{{SRC}}", src);
        }
        return """
                <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#08152B;">
                  <tr>
                    <td style="padding:22px 36px;color:#F8FBFF;font-size:18px;font-weight:700;">
                      UTE<span style="color:#38BDF8;">ChatBot</span> <span style="font-size:13px;font-weight:500;color:#C0CDE2;">· HCMUTE</span>
                    </td>
                  </tr>
                </table>
                """.strip();
    }

    private OtpEmailCopy copyFor(OtpPurpose purpose) {
        return switch (purpose) {
            case REGISTER -> new OtpEmailCopy(
                    "đăng ký tài khoản",
                    "Mã xác thực 6 chữ số có hiệu lực tối đa 3 phút để kích hoạt tài khoản UTEChatBot.",
                    "Mã xác thực đăng ký",
                    "Nhập mã bên dưới để kích hoạt tài khoản UTEChatBot.",
                    "#F4F7FC",
                    "#E2EBF6"
            );
            case FORGOT_PASSWORD -> new OtpEmailCopy(
                    "khôi phục mật khẩu",
                    "Mã xác thực 6 chữ số có hiệu lực tối đa 3 phút để đặt lại mật khẩu UTEChatBot.",
                    "Mã khôi phục mật khẩu",
                    "Nhập mã bên dưới để đặt lại mật khẩu tài khoản của bạn.",
                    "#FDFBF7",
                    "#F1E3C6"
            );
        };
    }

    private String buildHtmlContent(String otp, OtpEmailCopy copy, String bannerBlock) {
        String safeOtp = HtmlUtils.htmlEscape(otp == null ? "" : otp);
        return OTP_HTML_TEMPLATE
                .replace("{{PREHEADER}}", copy.preheader())
                .replace("{{BANNER_BLOCK}}", bannerBlock)
                .replace("{{HEADLINE}}", copy.headline())
                .replace("{{INTRO_TEXT}}", copy.introText())
                .replace("{{OTP_BG}}", copy.otpBg())
                .replace("{{OTP_BORDER}}", copy.otpBorder())
                .replace("{{OTP}}", safeOtp);
    }

    private record OtpEmailCopy(
            String action,
            String preheader,
            String headline,
            String introText,
            String otpBg,
            String otpBorder
    ) {}

    private static final String OTP_HTML_TEMPLATE = """
            <!DOCTYPE html>
            <html lang="vi" xmlns="http://www.w3.org/1999/xhtml">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <meta name="color-scheme" content="light dark" />
              <meta name="supported-color-schemes" content="light dark" />
              <meta name="format-detection" content="telephone=no, date=no, address=no, email=no" />
              <title>UTEChatBot - Xác thực mã OTP</title>
              <style>
                :root {
                  color-scheme: light dark;
                  supported-color-schemes: light dark;
                }
                @media only screen and (max-width: 600px) {
                  .ute-wrap { padding: 14px 10px !important; }
                  .ute-body { padding: 26px 20px 22px 20px !important; }
                  .ute-footer { padding: 16px 20px 22px 20px !important; }
                  .ute-otp { font-size: 32px !important; letter-spacing: 10px !important; padding-left: 10px !important; }
                }
                @media (prefers-color-scheme: dark) {
                  .ute-bg { background-color: #0B1120 !important; }
                  .ute-card { background-color: #152033 !important; border-color: #26364F !important; }
                  .ute-title { color: #F8FBFF !important; }
                  .ute-text { color: #CBD5E1 !important; }
                  .ute-muted { color: #94A3B8 !important; }
                  .ute-otp-box { background-color: #0F1A2E !important; border-color: #2C4266 !important; }
                  .ute-otp { color: #F8FBFF !important; }
                  .ute-divider { border-top-color: #24344D !important; }
                }
              </style>
            </head>
            <body class="ute-bg" style="margin:0;padding:0;background-color:#F4F6FA;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;-webkit-font-smoothing:antialiased;">
              <div style="display:none;max-height:0;overflow:hidden;mso-hide:all;font-size:1px;line-height:1px;color:#F4F6FA;opacity:0;">
                {{PREHEADER}}&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;&zwnj;&nbsp;
              </div>
              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" class="ute-bg" style="background-color:#F4F6FA;margin:0;padding:0;">
                <tr>
                  <td align="center" class="ute-wrap" style="padding:32px 16px;">
                    <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" class="ute-card" style="max-width:520px;background-color:#FFFFFF;border:1px solid #E2E8F0;border-radius:16px;overflow:hidden;">
                      <tr>
                        <td style="padding:0;line-height:0;background-color:#08152B;">
                          {{BANNER_BLOCK}}
                        </td>
                      </tr>
                      <tr>
                        <td class="ute-body" style="padding:34px 36px 26px 36px;">
                          <div class="ute-title" style="font-size:20px;font-weight:700;line-height:1.35;letter-spacing:-0.02em;color:#0B1A33;">
                            {{HEADLINE}}
                          </div>
                          <div class="ute-text" style="font-size:15px;line-height:1.55;color:#4E617D;padding-top:6px;">
                            {{INTRO_TEXT}}
                          </div>
                          <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="margin-top:26px;">
                            <tr>
                              <td align="center" class="ute-otp-box" style="background-color:{{OTP_BG}};border:1px solid {{OTP_BORDER}};border-radius:12px;padding:22px 16px;">
                                <div class="ute-otp" style="font-family:'SFMono-Regular',Consolas,'Liberation Mono',Menlo,'Courier New',monospace;font-size:38px;font-weight:700;line-height:1.2;letter-spacing:12px;padding-left:12px;color:#08152B;">
                                  {{OTP}}
                                </div>
                              </td>
                            </tr>
                          </table>
                          <div class="ute-muted" style="font-size:13px;line-height:1.5;color:#5B6E8A;padding-top:20px;">
                            Mã có hiệu lực <strong class="ute-title" style="color:#0B1A33;font-weight:600;">tối đa 3 phút</strong> và chỉ dùng một lần.
                          </div>
                        </td>
                      </tr>
                      <tr>
                        <td class="ute-footer ute-divider" style="border-top:1px solid #EDF2F8;padding:18px 36px 26px 36px;">
                          <div class="ute-muted" style="font-size:12px;line-height:1.55;color:#7B8CA6;">
                            Không chia sẻ mã này. Nếu bạn không yêu cầu, hãy bỏ qua email này.
                          </div>
                          <div class="ute-muted" style="font-size:12px;line-height:1.5;color:#94A3B8;padding-top:6px;">
                            UTEChatBot · Đồ án TLCN HCMUTE
                          </div>
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """;
}
