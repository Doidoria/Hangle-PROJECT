package com.example.demo.config.auth.jwt;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/** 인증 쿠키(Access / Refresh Token)의 생성·조회·삭제를 한곳에서 처리 */
public final class AuthCookies {

    private AuthCookies() {
    }

    public static void addAccessToken(HttpServletResponse response, String token) {
        add(response, JwtProperties.ACCESS_TOKEN_COOKIE_NAME, token, JwtProperties.ACCESS_TOKEN_EXPIRATION_TIME / 1000);
    }

    public static void addRefreshToken(HttpServletResponse response, String token) {
        add(response, JwtProperties.REFRESH_TOKEN_COOKIE_NAME, token, JwtProperties.REFRESH_TOKEN_EXPIRATION_TIME / 1000);
    }

    public static void clear(HttpServletResponse response) {
        add(response, JwtProperties.ACCESS_TOKEN_COOKIE_NAME, "", 0);
        add(response, JwtProperties.REFRESH_TOKEN_COOKIE_NAME, "", 0);
    }

    /** 쿠키 값 조회. 없거나 비어 있으면 null */
    public static String get(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    // 생성과 삭제의 속성이 같아야 브라우저가 같은 쿠키로 인식한다
    private static void add(HttpServletResponse response, String name, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .path("/")
                .httpOnly(true)
                .secure(true)
                .sameSite("None")
                .maxAge(maxAgeSeconds)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
