package com.tomatolive.common.security;

import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.UserStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Getter
@Builder
@AllArgsConstructor
public class UserPrincipal implements UserDetails {

    private final ValidateUserStatus validateUserStatus;

    private final UUID id;
    private final String name;
    private final String email;
    private final String phone;
    private final UserStatus status;
    private final Role role;
    private final Collection<? extends GrantedAuthority> authorities;

    /**
     * Maps a User entity into a UserPrincipal while excluding the password.
     * Builds a single GrantedAuthority from the user's single Role enum.
     */
    public static UserPrincipal from(User user) {
        Collection<? extends GrantedAuthority> grantedAuthorities =
                user.getRole() != null
                        ? List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
                        : Collections.emptyList();

        return UserPrincipal.builder()
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .status(user.getStatus())
                .role(user.getRole())
                .authorities(grantedAuthorities)
                .build();
    }

    /**
     * Convenience helper for service-layer checks.
     */
    public boolean isActive() {
        return UserStatus.ACTIVE.equals(this.status);
    }

    /**
     * Returns true if the user holds an ADMIN or MANAGER role.
     */
    public boolean isPrivileged() {
        return this.role == Role.ADMIN || this.role == Role.MANAGER;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return null; // Never expose password in security context
    }

    @Override
    public String getUsername() {
        return email != null ? email : phone;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return this.status != UserStatus.LOCKED && this.status != UserStatus.SUSPENDED;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return isActive();
    }
}