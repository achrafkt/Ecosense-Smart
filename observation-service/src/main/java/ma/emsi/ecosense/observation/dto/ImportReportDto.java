package ma.emsi.ecosense.observation.dto;

import ma.emsi.ecosense.observation.domain.ImportBatch;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Bilan d'un import. nbImportees = lignes stockées (valides + incomplètes) ;
 * nbIncompletes = stockées avec au moins une valeur manquante ;
 * nbRejetees = horodatage illisible ou valeur hors plage physique ;
 * nbDoublons = horodatage déjà présent pour ce capteur.
 */
public record ImportReportDto(
        Long id,
        String nomFichier,
        String capteurCode,
        LocalDateTime dateImport,
        int nbLignes,
        int nbImportees,
        int nbIncompletes,
        int nbRejetees,
        int nbDoublons,
        List<String> erreurs) {

    public static ImportReportDto from(ImportBatch b, List<String> erreurs) {
        return new ImportReportDto(b.getId(), b.getNomFichier(), b.getCapteurCode(), b.getDateImport(),
                b.getNbLignes(), b.getNbImportees(), b.getNbIncompletes(), b.getNbRejetees(), b.getNbDoublons(),
                erreurs);
    }
}
