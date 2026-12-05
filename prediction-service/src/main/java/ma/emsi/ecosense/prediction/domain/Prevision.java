package ma.emsi.ecosense.prediction.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Prévision multivariée émise à dateEmission (heure de la dernière mesure de la fenêtre de 72 h) :
 * 4 variables x 5 horizons = 20 valeurs. Unique par (capteur, modèle, date d'émission) : recalculer remplace.
 */
@Entity
@Table(name = "prevision",
        uniqueConstraints = @UniqueConstraint(name = "uk_prevision", columnNames = {"capteur_code", "modele", "date_emission"}),
        indexes = @Index(name = "idx_prevision_capteur", columnList = "capteur_code, modele, date_emission"))
public class Prevision {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "prevision_seq")
    @SequenceGenerator(name = "prevision_seq", sequenceName = "prevision_seq", allocationSize = 100)
    private Long id;

    @Column(name = "capteur_code", nullable = false)
    private String capteurCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ModeleIA modele;

    @Column(name = "date_emission", nullable = false)
    private LocalDateTime dateEmission;

    private LocalDateTime dateCalcul;

    @Enumerated(EnumType.STRING)
    private SourcePrevision source;

    /** Latence de l'inférence seule (ms), mesurée par ai-inference. */
    private Double latenceModeleMs;
    /** Latence de bout en bout côté prediction-service (lecture des mesures + appel REST + inférence), en ms. */
    private Double latenceTotaleMs;

    @OneToMany(mappedBy = "prevision", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("horizonH ASC, variable ASC")
    private List<ValeurPrevue> valeurs = new ArrayList<>();

    protected Prevision() {
    }

    public Prevision(String capteurCode, ModeleIA modele, LocalDateTime dateEmission, SourcePrevision source,
                     Double latenceModeleMs, Double latenceTotaleMs) {
        this.capteurCode = capteurCode;
        this.modele = modele;
        this.dateEmission = dateEmission;
        this.source = source;
        this.latenceModeleMs = latenceModeleMs;
        this.latenceTotaleMs = latenceTotaleMs;
        this.dateCalcul = LocalDateTime.now();
    }

    public void ajouter(Variable variable, int horizonH, LocalDateTime cible, double valeur) {
        valeurs.add(new ValeurPrevue(this, variable, horizonH, cible, valeur));
    }

    public Long getId() { return id; }
    public String getCapteurCode() { return capteurCode; }
    public ModeleIA getModele() { return modele; }
    public LocalDateTime getDateEmission() { return dateEmission; }
    public LocalDateTime getDateCalcul() { return dateCalcul; }
    public SourcePrevision getSource() { return source; }
    public Double getLatenceModeleMs() { return latenceModeleMs; }
    public Double getLatenceTotaleMs() { return latenceTotaleMs; }
    public List<ValeurPrevue> getValeurs() { return valeurs; }
    public void setLatenceTotaleMs(Double v) { this.latenceTotaleMs = v; }
}
