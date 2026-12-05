package ma.emsi.ecosense.prediction.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "valeur_prevue", indexes = @Index(name = "idx_valeur_cible", columnList = "cible, horizon_h"))
public class ValeurPrevue {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "valeur_seq")
    @SequenceGenerator(name = "valeur_seq", sequenceName = "valeur_seq", allocationSize = 500)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "prevision_id")
    private Prevision prevision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Variable variable;

    @Column(name = "horizon_h", nullable = false)
    private int horizonH;

    /** Instant visé = dateEmission + horizon. */
    @Column(nullable = false)
    private LocalDateTime cible;

    private double valeur;

    protected ValeurPrevue() {
    }

    ValeurPrevue(Prevision prevision, Variable variable, int horizonH, LocalDateTime cible, double valeur) {
        this.prevision = prevision;
        this.variable = variable;
        this.horizonH = horizonH;
        this.cible = cible;
        this.valeur = valeur;
    }

    public Long getId() { return id; }
    public Prevision getPrevision() { return prevision; }
    public Variable getVariable() { return variable; }
    public int getHorizonH() { return horizonH; }
    public LocalDateTime getCible() { return cible; }
    public double getValeur() { return valeur; }
}
