package ma.emsi.ecosense.alert.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "regle_alerte")
public class RegleAlerte {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Variable variable;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TypeRegle type;

    /** Horizon de la prévision comparée (ECART_PREVISION). */
    private Integer horizonH;

    private Double seuilMin;
    private Double seuilMax;

    /** Nombre d'heures identiques (CAPTEUR_FIGE). */
    private Integer dureeH;

    private String description;

    private boolean active = true;

    protected RegleAlerte() {
    }

    public RegleAlerte(Variable variable, TypeRegle type, Integer horizonH, Double seuilMin, Double seuilMax,
                       Integer dureeH, String description) {
        this.variable = variable;
        this.type = type;
        this.horizonH = horizonH;
        this.seuilMin = seuilMin;
        this.seuilMax = seuilMax;
        this.dureeH = dureeH;
        this.description = description;
    }

    public Long getId() { return id; }
    public Variable getVariable() { return variable; }
    public TypeRegle getType() { return type; }
    public Integer getHorizonH() { return horizonH; }
    public Double getSeuilMin() { return seuilMin; }
    public Double getSeuilMax() { return seuilMax; }
    public Integer getDureeH() { return dureeH; }
    public String getDescription() { return description; }
    public boolean isActive() { return active; }

    public void setSeuilMin(Double seuilMin) { this.seuilMin = seuilMin; }
    public void setSeuilMax(Double seuilMax) { this.seuilMax = seuilMax; }
    public void setDureeH(Integer dureeH) { this.dureeH = dureeH; }
    public void setActive(boolean active) { this.active = active; }
}
