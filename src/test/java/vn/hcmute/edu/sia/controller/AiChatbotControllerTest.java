package vn.hcmute.edu.sia.controller;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vn.hcmute.edu.sia.dto.response.GuestChatSessionResponse;
import vn.hcmute.edu.sia.service.AiChatbotService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AiChatbotControllerTest {

    @Test
    void getGuestSession_ExpiredSessionDoesNotClearNewerCookie() throws Exception {
        AiChatbotService service = mock(AiChatbotService.class);
        when(service.getGuestSession("expired")).thenReturn(new GuestChatSessionResponse(false, 0, 3, 3));
        AiChatbotController controller = new AiChatbotController(
                service, "guest_chat_session", false, "Lax", "http://localhost:3000");

        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/api/chat/ai/guest/session").cookie(new Cookie("guest_chat_session", "expired")))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.remainingTurns").value(3));
    }
}
