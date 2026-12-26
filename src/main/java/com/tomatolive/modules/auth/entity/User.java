package com.tomatolive.modules.auth.entity;

import com.tomatolive.common.entity.GlobalRecord;
import com.tomatolive.modules.auth.enums.AuthProvider;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder(toBuilder = true)
public class User extends GlobalRecord {

    @Column(nullable = false, length = 120)
    private String name;

    @Column(unique = true, length = 160)
    private String email;

    @Column(unique = true, length = 20)
    private String phone;

    /**
     * Nullable for OTP-only users who register without a password.
     */
    @Column(name = "password_hash")
    private String passwordHash;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "auth_provider", nullable = false, length = 20)
    private AuthProvider authProvider = AuthProvider.LOCAL;

    @Column(name = "google_id")
    private String providerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private Role role = Role.CUSTOMER;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status = UserStatus.INACTIVE;

    @Column(name = "token_version")
    @Builder.Default
    private Integer tokenVersion = 0;
}