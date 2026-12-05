package ma.emsi.ecosense.observation.service;

import ma.emsi.ecosense.observation.domain.Capteur;
import ma.emsi.ecosense.observation.dto.CapteurDto;
import ma.emsi.ecosense.observation.dto.ImportReportDto;
import ma.emsi.ecosense.observation.dto.ObservationDto;
import ma.emsi.ecosense.observation.repository.CapteurRepository;
import ma.emsi.ecosense.observation.repository.ImportBatchRepository;
import ma.emsi.ecosense.observation.repository.ObservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class ObservationQueryService {

    public static final int HEURES_PAR_DEFAUT = 72;
    private static final int HEURES_MAX = 24 * 366;

    private final CapteurRepository capteurs;
    private final ObservationRepository observations;
    private final ImportBatchRepository imports;

    public ObservationQueryService(CapteurRepository capteurs, ObservationRepository observations,
                                   ImportBatchRepository imports) {
        this.capteurs = capteurs;
        this.observations = observations;
        this.imports = imports;
    }

    public ObservationDto get(Long id) {
        return observations.findById(id).map(ObservationDto::from)
                .orElseThrow(() -> new NotFoundException("Observation " + id + " introuvable"));
    }

    /**
     * Série horaire ordonnée d'un capteur.
     * - debut et fin fournis : toutes les mesures de [debut, fin] ;
     * - sinon : les `heures` dernières heures se terminant à `fin` (par défaut, la dernière mesure),
     *   soit l'intervalle [fin - (heures - 1) h, fin]. Avec heures = 72 : la fenêtre du modèle.
     */
    public List<ObservationDto> serie(String capteurCode, Integer heures, LocalDateTime debut, LocalDateTime fin) {
        Capteur capteur = capteur(capteurCode);
        if (debut != null && fin != null) {
            if (debut.isAfter(fin)) throw new IllegalArgumentException("debut doit précéder fin");
            return map(capteur, debut, fin);
        }
        int h = heures == null ? HEURES_PAR_DEFAUT : heures;
        if (h < 1 || h > HEURES_MAX) throw new IllegalArgumentException("heures doit être entre 1 et " + HEURES_MAX);
        LocalDateTime end = fin != null ? fin
                : observations.findTopByCapteurOrderByHorodatageDesc(capteur).map(o -> o.getHorodatage()).orElse(null);
        if (end == null) return List.of();
        return map(capteur, end.minusHours(h - 1L), end);
    }

    public List<CapteurDto> capteurs() {
        return capteurs.findAll().stream().map(CapteurDto::from).toList();
    }

    public List<ImportReportDto> imports() {
        return imports.findAllByOrderByDateImportDesc().stream().map(b -> ImportReportDto.from(b, List.of())).toList();
    }

    private Capteur capteur(String code) {
        return capteurs.findByCode(code).orElseThrow(() -> new NotFoundException("Capteur " + code + " introuvable"));
    }

    private List<ObservationDto> map(Capteur c, LocalDateTime debut, LocalDateTime fin) {
        return observations.findByCapteurAndHorodatageBetweenOrderByHorodatageAsc(c, debut, fin)
                .stream().map(ObservationDto::from).toList();
    }
}
