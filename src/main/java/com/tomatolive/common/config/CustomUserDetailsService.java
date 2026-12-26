package com.tomatolive.common.config;


import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.repository.AuthRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Loads user details from PostgreSQL using either email or phone number as the identifier.
 */
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final AuthRepository repository;

    @Override
    public UserDetails loadUserByUsername(String identifier) throws UsernameNotFoundException {
        String trimmedIdentifier = identifier.trim();

        // Lookup user by matching either email or phone number.
        User user = repository.findByEmailOrPhone(trimmedIdentifier, trimmedIdentifier)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "User not found with email or phone: " + trimmedIdentifier
                ));

        // Use the exact identifier that matched (or prefer email if present, else phone) as the principal username.
        String principalUsername = user.getEmail() != null ? user.getEmail() : user.getPhone();

        return new org.springframework.security.core.userdetails.User(
                principalUsername,
                user.getPasswordHash() != null ? user.getPasswordHash() : "",
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
        );
    }
}