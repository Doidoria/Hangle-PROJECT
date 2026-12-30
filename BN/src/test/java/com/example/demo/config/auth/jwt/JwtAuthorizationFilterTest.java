package com.example.demo.config.auth.jwt;

import com.example.demo.config.auth.redis.RedisUtil;
import com.example.demo.domain.user.entity.User;
import com.example.demo.domain.user.repository.UserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.Key;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DB와 Redis 없이 실행되는 인증 필터 테스트 */
class JwtAuthorizationFilterTest {

    private static final String VICTIM = "victim@test.com";
    private static final String ACCESS = JwtProperties.ACCESS_TOKEN_COOKIE_NAME;
    private static final String REFRESH = JwtProperties.REFRESH_TOKEN_COOKIE_NAME;

    private final Key key = Keys.hmacShaKeyFor(KeyGenerator.getKeygen());
    private final FakeRedis redis = new FakeRedis();
    private JwtTokenProvider tokenProvider;
    private RefreshTokenService refreshTokenService;
    private JwtAuthorizationFilter filter;

    @BeforeEach
    void setUp() {
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.findByUserid(VICTIM))
                .thenReturn(User.builder().userid(VICTIM).username("victim").role("ROLE_USER").build());

        tokenProvider = new JwtTokenProvider();
        tokenProvider.setKey(key);
        ReflectionTestUtils.setField(tokenProvider, "userRepository", userRepository);
        refreshTokenService = new RefreshTokenService(redis, tokenProvider, userRepository);
        filter = new JwtAuthorizationFilter(tokenProvider, refreshTokenService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("userid 쿠키만으로는 로그인된 사용자의 토큰을 재발급받을 수 없다")
    void useridCookieAloneIsRejected() throws Exception {
        login();

        Result result = request(new Cookie("userid", VICTIM));

        assertThat(result.userid()).isNull();
        assertThat(result.response().getCookie(ACCESS)).isNull();
    }

    @Test
    @DisplayName("Access Token이 없어도 저장된 값과 같은 Refresh Token이면 재발급한다")
    void validRefreshTokenIsReissued() throws Exception {
        Result result = request(new Cookie(REFRESH, login()));

        assertThat(result.userid()).isEqualTo(VICTIM);
        assertThat(result.response().getCookie(ACCESS).getValue()).isNotBlank();
        assertThat(result.response().getCookie(REFRESH)).isNull();
    }

    @Test
    @DisplayName("서명이 유효해도 저장된 값과 다른 Refresh Token은 거부하고 현재 로그인은 유지한다")
    void outdatedRefreshTokenIsRejected() throws Exception {
        String old = login();
        String current = login();

        assertThat(request(new Cookie(REFRESH, old)).userid()).isNull();
        assertThat(request(new Cookie(REFRESH, current)).userid()).isEqualTo(VICTIM);
    }

    @Test
    @DisplayName("다른 키로 서명한 Refresh Token은 거부한다")
    void forgedRefreshTokenIsRejected() throws Exception {
        login();
        String forged = refreshToken(Keys.hmacShaKeyFor(KeyGenerator.getKeygen()), 60_000);

        assertThat(request(new Cookie(REFRESH, forged)).userid()).isNull();
    }

    @Test
    @DisplayName("로그아웃하면 복사해 둔 Refresh Token도 쓸 수 없다")
    void revokedRefreshTokenIsRejected() throws Exception {
        String token = login();
        refreshTokenService.revokeByToken(token);

        Result result = request(new Cookie(REFRESH, token));

        assertThat(result.userid()).isNull();
        assertThat(result.response().getCookie(REFRESH).getMaxAge()).isZero();
    }

    @Test
    @DisplayName("만료가 가까우면 한 번만 교체하고, 동시에 온 이전 토큰 요청도 허용한다")
    void rotatesOnceNearExpiry() throws Exception {
        String old = refreshToken(key, 60_000);
        refreshTokenService.save(VICTIM, old);

        Result first = request(new Cookie(REFRESH, old));
        Result second = request(new Cookie(REFRESH, old));

        String rotated = first.response().getCookie(REFRESH).getValue();
        assertThat(rotated).isNotEqualTo(old);
        assertThat(second.userid()).isEqualTo(VICTIM);
        assertThat(second.response().getCookie(REFRESH)).isNull();
        assertThat(request(new Cookie(REFRESH, rotated)).userid()).isEqualTo(VICTIM);
    }

    private String login() {
        String token = tokenProvider.createRefreshToken(VICTIM);
        refreshTokenService.save(VICTIM, token);
        return token;
    }

    private String refreshToken(Key signingKey, long validMs) {
        return Jwts.builder()
                .setSubject(VICTIM)
                .setExpiration(new Date(System.currentTimeMillis() + validMs))
                .signWith(signingKey)
                .compact();
    }

    private Result request(Cookie... cookies) throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/user/me");
        request.setCookies(cookies);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return new Result(authentication == null ? null : authentication.getName(), response);
    }

    private record Result(String userid, MockHttpServletResponse response) {
    }

    /** 만료 시간은 무시하는 메모리 저장소 */
    private static class FakeRedis extends RedisUtil {
        private final Map<String, String> data = new HashMap<>();

        FakeRedis() {
            super(null);
        }

        @Override
        public void setDataExpire(String key, String value, long duration) {
            data.put(key, value);
        }

        @Override
        public boolean setIfAbsent(String key, String value, long duration) {
            return data.putIfAbsent(key, value) == null;
        }

        @Override
        public String getStringData(String key) {
            return data.get(key);
        }

        @Override
        public void delete(String key) {
            data.remove(key);
        }
    }
}
