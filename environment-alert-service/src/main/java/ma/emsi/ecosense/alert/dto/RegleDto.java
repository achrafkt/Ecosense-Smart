package ma.emsi.ecosense.alert.dto;

import ma.emsi.ecosense.alert.domain.RegleAlerte;
import ma.emsi.ecosense.alert.domain.TypeRegle;
import ma.emsi.ecosense.alert.domain.Variable;

public record RegleDto(Long id, Variable variable, TypeRegle type, Integer horizonH, Double seuilMin, Double seuilMax,
                       Integer dureeH, String description, boolean active) {

    public static RegleDto from(RegleAlerte r) {
        return new RegleDto(r.getId(), r.getVariable(), r.getType(), r.getHorizonH(), r.getSeuilMin(), r.getSeuilMax(),
                r.getDureeH(), r.getDescription(), r.isActive());
    }
}
