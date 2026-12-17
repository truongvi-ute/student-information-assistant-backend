package vn.hcmute.edu.sia.service;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.service.implement.BrevoEmailServiceImpl;

import static org.assertj.core.api.Assertions.assertThat;

class BrevoEmailServiceImplTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile String apiKey;
    private volatile JsonNode body;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v3";
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @ParameterizedTest
    @CsvSource({
            "REGISTER,đăng ký tài khoản,Mã xác thực đăng ký,#F4F7FC",
            "FORGOT_PASSWORD,khôi phục mật khẩu,Mã khôi phục mật khẩu,#FDFBF7"
    })
    void sendsVietnameseEmailForCorrectPurpose(
            OtpPurpose purpose,
            String action,
            String headline,
            String otpBoxBg
    ) {
        EmailService service = startServer(201);
        assertThat(service.sendOtp("user@example.com", "012345", purpose)).isEqualTo(OtpDeliveryStatus.ACCEPTED);
        assertThat(requests.get()).isOne();
        assertThat(apiKey).isEqualTo("test-key");
        assertThat(body.at("/sender/email").asString()).isEqualTo("sender@example.com");
        assertThat(body.at("/to/0/email").asString()).isEqualTo("user@example.com");
        assertThat(body.get("subject").asString()).contains(action).doesNotContain("012345");
        assertThat(body.get("textContent").asString()).contains(action, "012345", "tối đa 3 phút", "một lần");

        String htmlContent = body.get("htmlContent").asString();
        assertThat(htmlContent).contains(
                "012345",
                headline,
                otpBoxBg,
                "tối đa 3 phút",
                "một lần",
                "UTEChatBot",
                "HCMUTE",
                "cid:utechatbot-otp-banner.jpg"
        );
        assertThat(htmlContent.toLowerCase(Locale.ROOT)).doesNotContain("<svg", "data:image/");
        assertThat(htmlContent).doesNotContain("{{", "}}", "hiệu lực trong 3 phút");
        assertThat(htmlContent.getBytes(StandardCharsets.UTF_8).length).isLessThan(102 * 1024);

        int firstTableIndex = htmlContent.indexOf("<table");
        assertThat(firstTableIndex).isPositive();
        assertThat(htmlContent.substring(0, firstTableIndex)).doesNotContain("012345");

        assertThat(body.at("/attachment/0/name").asString()).isEqualTo("utechatbot-otp-banner.jpg");
        assertThat(body.at("/attachment/0/content").asString()).isNotBlank();
    }

    @Test
    void usesPublicBannerUrlWithoutAttachmentWhenConfigured() {
        startServer(201);
        var service = new BrevoEmailServiceImpl(
                baseUrl,
                "test-key",
                "sender@example.com",
                "UTEChatBot",
                1000,
                3000,
                "https://cdn.example.com/utechatbot-otp-banner.jpg"
        );

        assertThat(service.sendOtp("user@example.com", "012345", OtpPurpose.REGISTER))
                .isEqualTo(OtpDeliveryStatus.ACCEPTED);

        String htmlContent = body.get("htmlContent").asString();
        assertThat(htmlContent).contains("https://cdn.example.com/utechatbot-otp-banner.jpg");
        assertThat(htmlContent).doesNotContain("cid:");
        assertThat(body.has("attachment")).isFalse();
    }

    @Test
    void escapesHtmlInOtpPayload() {
        EmailService service = startServer(201);
        assertThat(service.sendOtp("user@example.com", "<12&34>", OtpPurpose.REGISTER))
                .isEqualTo(OtpDeliveryStatus.ACCEPTED);

        String htmlContent = body.get("htmlContent").asString();
        assertThat(htmlContent).contains("&lt;12&amp;34&gt;");
        assertThat(htmlContent).doesNotContain("<12&34>");
    }

    @ParameterizedTest
    @CsvSource({"400,REJECTED", "401,REJECTED", "429,REJECTED", "408,UNKNOWN", "503,UNKNOWN"})
    void classifiesResponseWithoutRetry(int status, OtpDeliveryStatus expected) {
        EmailService service = startServer(status);
        assertThat(service.sendOtp("user@example.com", "012345", OtpPurpose.REGISTER)).isEqualTo(expected);
        assertThat(requests.get()).isOne();
    }

    @Test
    void timeoutDoesNotTriggerAnotherEmail() {
        EmailService service = startServer(0);
        assertThat(service.sendOtp("user@example.com", "012345", OtpPurpose.REGISTER))
                .isEqualTo(OtpDeliveryStatus.UNKNOWN);
        assertThat(requests.get()).isOne();
    }

    @Test
    void missingConfigurationDoesNotSend() {
        startServer(201);
        var service = new BrevoEmailServiceImpl(baseUrl, "", "", "UTEChatBot", 500, 500);
        assertThat(service.sendOtp("user@example.com", "012345", OtpPurpose.REGISTER))
                .isEqualTo(OtpDeliveryStatus.REJECTED);
        assertThat(requests.get()).isZero();
    }

    private EmailService startServer(int status) {
        server.createContext("/v3/smtp/email", exchange -> {
            requests.incrementAndGet();
            apiKey = exchange.getRequestHeaders().getFirst("api-key");
            body = new ObjectMapper().readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (status == 0) {
                return;
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        return new BrevoEmailServiceImpl(baseUrl, "test-key", "sender@example.com", "UTEChatBot",
                1000, status == 0 ? 300 : 3000);
    }
}
