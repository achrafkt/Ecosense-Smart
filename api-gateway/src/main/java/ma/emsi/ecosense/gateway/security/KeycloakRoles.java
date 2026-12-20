package ma.emsi.ecosense.gateway.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rôles de royaume Keycloak (claim realm_access.roles) -> autorités ROLE_*.
 * ADMIN est un rôle composite qui inclut OPERATEUR : Keycloak le développe déjà dans le jeton, on l'applique aussi
 * ici pour qu'un jeton ne portant que ADMIN reste valable sur les routes OPERATEUR.
 */
public final class KeycloakRoles implements Converter<Jwt, Collection<GrantedAuthority>> {

    public static final String OPERATEUR = "OPERATEUR";
    public static final String ADMIN = "ADMIN";
    public static final String SERVICE = "SERVICE";

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();
        if (jwt.getClaim("realm_access") instanceof Map<?, ?> realmAccess
                && realmAccess.get("roles") instanceof Collection<?> liste) {
            liste.forEach(r -> roles.add(String.valueOf(r)));
        }
        if (roles.contains(ADMIN)) roles.add(OPERATEUR);
        List<GrantedAuthority> out = roles.stream()
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
        return out;
    }
}
