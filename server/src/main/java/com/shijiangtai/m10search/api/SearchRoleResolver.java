package com.shijiangtai.m10search.api;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Resolves the current role set for M10.
 *
 * <p>{@code CurrentUser.type} is the primary account type and cannot represent
 * a teacher who is also an admin. Search is enabled by the `search:use`
 * permission, so the role set must come from the JWT `roles` claim (multi-role,
 * V14) with the same fallbacks as {@code PermissionAuthorizationManager}.
 */
@Component
public class SearchRoleResolver {

    public Set<String> currentRoles() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return Set.of();
        }
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            List<String> claim = jwt.getClaimAsStringList("roles");
            if (claim != null && !claim.isEmpty()) {
                return normalize(claim);
            }
            String type = jwt.getClaimAsString("account_type");
            if (type != null && !type.isBlank()) {
                return Set.of(type.toLowerCase(Locale.ROOT));
            }
        }
        Set<String> fromAuthorities = new HashSet<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith("ROLE_")) {
                fromAuthorities.add(value.substring("ROLE_".length()).toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(fromAuthorities);
    }

    private static Set<String> normalize(List<String> roles) {
        Set<String> values = new HashSet<>();
        for (String role : roles) {
            if (role != null && !role.isBlank()) {
                values.add(role.toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(values);
    }
}
