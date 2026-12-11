package com.foremen.qa.support;

import com.foremen.qa.fixtures.OtpFixture;
import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;

import java.util.Map;

/**
 * Email-OTP sign-in used as a fallback when a password login is refused. CLIENT accounts never log in
 * with a password (FOR-03-05: {@code /api/auth/login} answers 401 for a client), so a test that needs a
 * client token requests a code, reads it from {@code otp_tokens} (no mail delivery on the docker stack)
 * and verifies it. For a non-client the backend issues no code, so the caller keeps its original error.
 */
public final class OtpLogin {

    private OtpLogin() {
    }

    /** @return the access token, or {@code null} when no OTP code was issued for {@code email} */
    public static String tryLogin(APIRequestContext request, String email) {
        APIResponse requested = request.post("/api/auth/otp/request",
                RequestOptions.create().setData(Map.of("email", email)));
        if (!requested.ok()) {
            return null;
        }
        OtpFixture otp = new OtpFixture();
        String code = null;
        for (int attempt = 0; attempt < 12 && code == null; attempt++) {
            code = otp.latestCode(email);
            if (code == null) {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        if (code == null) {
            return null;
        }
        APIResponse verified = request.post("/api/auth/otp/verify",
                RequestOptions.create().setData(Map.of("email", email, "code", code)));
        if (!verified.ok()) {
            return null;
        }
        return JsonParser.parseString(verified.text()).getAsJsonObject().get("accessToken").getAsString();
    }
}
