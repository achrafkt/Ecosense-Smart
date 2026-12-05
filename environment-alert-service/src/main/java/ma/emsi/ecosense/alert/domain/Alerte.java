package ma.emsi.ecosense.alert.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "alerte",
        uniqueConstraints = @UniqueConstraint(name = "uk_alerte",
                columnNames = {"capteur_code", "horodatage", "variable", "type"}),
        indexes = {@Index(name = "idx_alerte_statut", columnList = "statut"),
                   @Index(name = "idx_alerte_horodatage", columnList = "horodatage")})
public class Alerte {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "capteur_code", nullable = false)
    private String capteurCode;

    /** Instant de la mesure concernée (fin de l'heure). */
    @Column(nullable = false)
    private LocalDateTime horodatage;

    private LocalDateTime dateDeclenchement;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Variable variable;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TypeRegle type;

    @Enumerated(EnumType.STRING)
    private Severite severite;

    @Enumerated(EnumType.STRING)
    private StatutAlerte statut = StatutAlerte.OUVERTE;

    /** Références inter-services par identifiant (pas de clé étrangère). */
    private Long observationId;
    private Long previsionId;
    private Long regleId;

    private Double valeurMesuree;
    private Double valeurPrevue;
    private Double ecart;

    @Column(length = 500)
    private String message;

    private LocalDateTime dateAcquittement;

    protected Alerte() {
    }

    public Alerte(String capteurCode, LocalDateTime horodatage, Variable variable, TypeRegle type, Severite severite,
                  Long observationId, Long previsionId, Long regleId, Double valeurMesuree, Double valeurPrevue,
                  Double ecart, String message) {
        this.capteurCode = capteurCode;
        this.horodatage = horodatage;
        this.variable = variable;
        this.type = type;
        this.severite = severite;
        this.observationId = observationId;
        this.previsionId = previsionId;
        this.regleId = regleId;
        this.valeurMesuree = valeurMesuree;
        this.valeurPrevue = valeurPrevue;
        this.ecart = ecart;
        this.message = message;
        this.dateDeclenchement = LocalDateTime.now();
    }

    public void acquitter() {
        this.statut = StatutAlerte.ACQUITTEE;
        this.dateAcquittement = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getCapteurCode() { return capteurCode; }
    public LocalDateTime getHorodatage() { return horodatage; }
    public LocalDateTime getDateDeclenchement() { return dateDeclenchement; }
    public Variable getVariable() { return variable; }
    public TypeRegle getType() { return type; }
    public Severite getSeverite() { return severite; }
    public StatutAlerte getStatut() { return statut; }
    public Long getObservationId() { return observationId; }
    public Long getPrevisionId() { return previsionId; }
    public Long getRegleId() { return regleId; }
    public Double getValeurMesuree() { return valeurMesuree; }
    public Double getValeurPrevue() { return valeurPrevue; }
    public Double getEcart() { return ecart; }
    public String getMessage() { return message; }
    public LocalDateTime getDateAcquittement() { return dateAcquittement; }
}
