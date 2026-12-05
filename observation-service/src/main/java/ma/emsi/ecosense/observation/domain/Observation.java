package ma.emsi.ecosense.observation.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Mesure horaire d'un capteur. Convention : l'horodatage est la FIN de l'heure
 * (moyenne des mesures sur ]t-1h, t]), comme dans le notebook v2 et le service d'inférence.
 * Les grandeurs peuvent être nulles (mesure manquante) : la mesure est alors stockée avec valide = false.
 */
@Entity
@Table(name = "observation",
        uniqueConstraints = @UniqueConstraint(name = "uk_obs_capteur_horodatage", columnNames = {"capteur_id", "horodatage"}),
        indexes = @Index(name = "idx_obs_capteur_horodatage", columnList = "capteur_id, horodatage"))
public class Observation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "capteur_id")
    private Capteur capteur;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "import_batch_id")
    private ImportBatch importBatch;

    @Column(nullable = false)
    private LocalDateTime horodatage;

    private Double pression;            // p (mbar)
    private Double temperature;         // T (degC)
    private Double humidite;            // rh (%)
    private Double vpMax;               // VPmax (mbar)
    private Double vpDef;               // VPdef (mbar)
    private Double humiditeSpecifique;  // sh (g/kg)
    private Double densiteAir;          // rho (g/m**3)
    private Double vitesseVent;         // wv (m/s)
    private Double ventX;               // Wx
    private Double ventY;               // Wy

    private boolean valide;

    protected Observation() {
    }

    public Observation(Capteur capteur, ImportBatch importBatch, Measurement m) {
        this.capteur = capteur;
        this.importBatch = importBatch;
        this.horodatage = m.horodatage();
        this.pression = m.pression();
        this.temperature = m.temperature();
        this.humidite = m.humidite();
        this.vpMax = m.vpMax();
        this.vpDef = m.vpDef();
        this.humiditeSpecifique = m.humiditeSpecifique();
        this.densiteAir = m.densiteAir();
        this.vitesseVent = m.vitesseVent();
        this.ventX = m.ventX();
        this.ventY = m.ventY();
        this.valide = m.complete();
    }

    public Long getId() { return id; }
    public Capteur getCapteur() { return capteur; }
    public ImportBatch getImportBatch() { return importBatch; }
    public LocalDateTime getHorodatage() { return horodatage; }
    public Double getPression() { return pression; }
    public Double getTemperature() { return temperature; }
    public Double getHumidite() { return humidite; }
    public Double getVpMax() { return vpMax; }
    public Double getVpDef() { return vpDef; }
    public Double getHumiditeSpecifique() { return humiditeSpecifique; }
    public Double getDensiteAir() { return densiteAir; }
    public Double getVitesseVent() { return vitesseVent; }
    public Double getVentX() { return ventX; }
    public Double getVentY() { return ventY; }
    public boolean isValide() { return valide; }
}
