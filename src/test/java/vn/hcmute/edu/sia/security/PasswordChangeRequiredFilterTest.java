package vn.hcmute.edu.sia.security;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;

class PasswordChangeRequiredFilterTest {

    private PasswordChangeRequiredFilter filter;

    @BeforeEach
    void setUp() {
        filter = new PasswordChangeRequiredFilter(JsonMapper.builder().build());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilter_PendingAdvisorAccessingUsersMe_AllowsRequestThrough() throws Exception {
        authenticateAs(AccountRole.ADVISOR, true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.setServletPath("/api/users/me");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilter(request, response, filterChain);

        assertNotNull(filterChain.getRequest());
        assertEquals(HttpStatus.OK.value(), response.getStatus());
    }

    @Test
    void doFilter_PendingAdminPostingChangePassword_AllowsRequestThrough() throws Exception {
        authenticateAs(AccountRole.ADMIN, true);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/change-password");
        request.setServletPath("/api/auth/change-password");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilter(request, response, filterChain);

        assertNotNull(filterChain.getRequest());
    }

    @Test
    void doFilter_PendingAdvisorAccessingProtectedEndpoint_ReturnsForbiddenJson() throws Exception {
        authenticateAs(AccountRole.ADVISOR, true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.setServletPath("/api/documents");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilter(request, response, filterChain);

        assertNull(filterChain.getRequest());
        assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
        assertTrue(response.getContentAsString().contains("You must change your password before accessing this resource."));
    }

    @Test
    void doFilter_StudentAccount_AllowsRequestThrough() throws Exception {
        authenticateAs(AccountRole.STUDENT, true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.setServletPath("/api/documents");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilter(request, response, filterChain);

        assertNotNull(filterChain.getRequest());
    }

    private static void authenticateAs(AccountRole role, boolean passwordChangeRequired) {
        Account account = new Account(
                "Test User",
                "user@hcmute.edu.vn",
                "hash",
                role,
                AccountAccessStatus.ACTIVE,
                passwordChangeRequired
        );
        ReflectionTestUtils.setField(account, "id", UUID.randomUUID());
        AccountPrincipal principal = new AccountPrincipal(account);
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                principal.getAuthorities()
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
