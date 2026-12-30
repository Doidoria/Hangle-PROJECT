package com.example.demo.config.auth.jwt;

import com.example.demo.config.auth.redis.RedisUtil;
import com.example.demo.domain.user.entity.User;
import com.example.demo.domain.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * Refresh Token 저장·검증·교체·폐기.
 * 사용자는 쿠키로 받은 Refresh Token의 서명된 subject로만 식별하고,
 * Redis에 저장된 값과 같을 때만 Access Token을 재발급한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final String KEY_PREFIX = "RT:";
    private static final String PREVIOUS_KEY_PREFIX = "RT_PREV:";
    private static final long TTL_SECONDS = JwtProperties.REFRESH_TOKEN_EXPIRATION_TIME / 1000;
    private static final long ROTATE_BEFORE_MS = 1000L * 60 * 5; // 잔여시간이 5분 미만이면 교체
    private static final long PREVIOUS_TTL_SECONDS = 30;         // 교체 직후 동시에 들어온 요청 허용 시간

    private final RedisUtil redisUtil;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;

    /** newRefreshToken은 교체된 경우에만 값이 있다 */
    public record Reissued(String accessToken, String newRefreshToken) {
    }

    public void save(String userid, String refreshToken) {
        redisUtil.setDataExpire(KEY_PREFIX + userid, refreshToken, TTL_SECONDS);
    }

    public Optional<Reissued> reissue(String refreshToken) {
        Claims claims = parse(refreshToken);
        if (claims == null) {
            return Optional.empty();
        }

        String userid = claims.getSubject();
        boolean current = matches(refreshToken, KEY_PREFIX + userid);
        if (!current && !matches(refreshToken, PREVIOUS_KEY_PREFIX + userid)) {
            log.warn("[JWT] 저장된 값과 다른 Refresh Token으로 재발급 시도");
            return Optional.empty();
        }

        User user = userRepository.findByUserid(userid);
        if (user == null) {
            revoke(userid);
            return Optional.empty();
        }

        String newRefreshToken = null;
        long remaining = claims.getExpiration().getTime() - System.currentTimeMillis();
        // 동시에 여러 요청이 와도 setIfAbsent에 성공한 요청 하나만 교체한다
        if (current && remaining < ROTATE_BEFORE_MS
                && redisUtil.setIfAbsent(PREVIOUS_KEY_PREFIX + userid, refreshToken, PREVIOUS_TTL_SECONDS)) {
            newRefreshToken = jwtTokenProvider.createRefreshToken(userid);
            save(userid, newRefreshToken);
        }

        return Optional.of(new Reissued(jwtTokenProvider.createAccessToken(userid, user.getRole()), newRefreshToken));
    }

    /** 로그아웃: 토큰의 주인이고 현재 유효한 토큰일 때만 폐기 (남의 로그아웃 방지) */
    public void revokeByToken(String refreshToken) {
        Claims claims = parse(refreshToken);
        if (claims == null) {
            return;
        }
        String userid = claims.getSubject();
        if (matches(refreshToken, KEY_PREFIX + userid) || matches(refreshToken, PREVIOUS_KEY_PREFIX + userid)) {
            revoke(userid);
        }
    }

    public void revoke(String userid) {
        redisUtil.delete(KEY_PREFIX + userid);
        redisUtil.delete(PREVIOUS_KEY_PREFIX + userid);
    }

    private Claims parse(String refreshToken) {
        if (refreshToken == null) {
            return null;
        }
        try {
            return jwtTokenProvider.parseValidClaims(refreshToken);
        } catch (JwtException | IllegalArgumentException e) {
            return null; // 만료, 위조, 형식 오류
        }
    }

    private boolean matches(String token, String key) {
        String stored = redisUtil.getStringData(key);
        return stored != null && MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }
}
