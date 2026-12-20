package ma.emsi.ecosense.observation.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Rôles de royaume Keycloak (claim realm_access.roles) -> autorités ROLE_* (même conversion que la passerelle).
 * ADMIN est composite et inclut OPERATEUR : Keycloak le développe dans le jeton, on l'applique aussi ici.
 */
public final class KeycloakRoles implements Converter<Jwt, Collection<GrantedAuthority>> {

    /** Expressions @PreAuthorize de la matrice des droits. */
    public static final String OPERATEUR = "hasRole('OPERATEUR')";
    public static final String ADMIN = "hasRole('ADMIN')";
    public static final String SERVICE = "hasRole('SERVICE')";
    /** Lecture par un utilisateur, ou par un autre service (OpenFeign, jeton client credentials). */
    public static final String OPERATEUR_OU_SERVICE = "hasAnyRole('OPERATEUR', 'SERVICE')";

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();
        if (jwt.getClaim("realm_access") instanceof Map<?, ?> realmAccess
                && realmAccess.get("roles") instanceof Collection<?> liste) {
            liste.forEach(r -> roles.add(String.valueOf(r)));
        }
        if (roles.contains("ADMIN")) roles.add("OPERATEUR");
        return roles.stream().<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
    }
}
