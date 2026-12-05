package ma.emsi.ecosense.alert.dto;

import ma.emsi.ecosense.alert.domain.*;

import java.time.LocalDateTime;

public record AlerteDto(Long id, String capteurCode, LocalDateTime horodatage, Variable variable, String unite,
                        TypeRegle type, Severite severite, StatutAlerte statut, Double valeurMesuree,
                        Double valeurPrevue, Double ecart, String message, Long observationId, Long previsionId,
                        Long regleId, LocalDateTime dateDeclenchement, LocalDateTime dateAcquittement) {

    public static AlerteDto from(Alerte a) {
        return new AlerteDto(a.getId(), a.getCapteurCode(), a.getHorodatage(), a.getVariable(),
                a.getVariable().unite(), a.getType(), a.getSeverite(), a.getStatut(), a.getValeurMesuree(),
                a.getValeurPrevue(), a.getEcart(), a.getMessage(), a.getObservationId(), a.getPrevisionId(),
                a.getRegleId(), a.getDateDeclenchement(), a.getDateAcquittement());
    }
}
