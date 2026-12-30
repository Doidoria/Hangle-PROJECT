package com.example.demo.domain.user.dto;

import com.example.demo.domain.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserDtoTest {

    @Test
    @DisplayName("가입 요청에 id, role, 인증 여부를 넣어도 반영하지 않는다")
    void ignoresPrivilegedFields() {
        UserDto dto = UserDto.builder()
                .id(1L).userid("user@test.com").username("user").password("pw")
                .role("ROLE_ADMIN").isCertified(true)
                .build();

        User user = dto.toEntity();

        assertThat(user.getId()).isNull();
        assertThat(user.getRole()).isEqualTo("ROLE_USER");
        assertThat(user.getIsCertified()).isFalse();
        assertThat(user.getUserid()).isEqualTo("user@test.com");
    }
}
