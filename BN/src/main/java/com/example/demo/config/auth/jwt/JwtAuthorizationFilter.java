package com.example.demo.config.auth.jwt;

import io.jsonwebtoken.ExpiredJwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Access Token으로 인증하고, 없거나 만료됐으면 Refresh Token 쿠키로 재발급한다.
 * 인증에 실패하면 쿠키를 지우고 비로그인 상태로 넘긴다. 보호된 API의 401 응답은 SecurityConfig가 처리한다.
 */
@Slf4j
@RequiredArgsConstructor
public class JwtAuthorizationFilter extends OncePerRequestFilter {

    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenService refreshTokenService;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // 로그아웃은 만료된 토큰으로도 가능해야 하므로 재발급하지 않고 통과
        return "/api/user/logout".equals(uri)
                || uri.startsWith("/uploads")
                || uri.startsWith("/swagger")
                || uri.startsWith("/v3/api-docs");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String accessToken = AuthCookies.get(request, JwtProperties.ACCESS_TOKEN_COOKIE_NAME);
        String refreshToken = AuthCookies.get(request, JwtProperties.REFRESH_TOKEN_COOKIE_NAME);

        Authentication authentication = authenticate(accessToken);
        if (authentication == null && refreshToken != null) {
            authentication = reissue(refreshToken, response);
        }

        if (authentication != null) {
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } else if (accessToken != null || refreshToken != null) {
            AuthCookies.clear(response);
        }
        chain.doFilter(request, response);
    }

    private Authentication authenticate(String accessToken) {
        if (accessToken == null) {
            return null;
        }
        try {
            return jwtTokenProvider.validateToken(accessToken)
                    ? jwtTokenProvider.getAuthentication(accessToken)
                    : null;
        } catch (ExpiredJwtException e) {
            return null;
        } catch (RuntimeException e) {
            log.warn("[JWT] Access Token 인증 실패: {}", e.getMessage());
            return null;
        }
    }

    private Authentication reissue(String refreshToken, HttpServletResponse response) {
        Optional<RefreshTokenService.Reissued> reissued = refreshTokenService.reissue(refreshToken);
        if (reissued.isEmpty()) {
            return null;
        }
        RefreshTokenService.Reissued tokens = reissued.get();
        AuthCookies.addAccessToken(response, tokens.accessToken());
        if (tokens.newRefreshToken() != null) {
            AuthCookies.addRefreshToken(response, tokens.newRefreshToken());
        }
        return jwtTokenProvider.getAuthentication(tokens.accessToken());
    }
}
