package ma.emsi.ecosense.observation.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "capteur")
public class Capteur {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    private String nom;

    private String localisation;

    protected Capteur() {
    }

    public Capteur(String code, String nom, String localisation) {
        this.code = code;
        this.nom = nom;
        this.localisation = localisation;
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getNom() { return nom; }
    public String getLocalisation() { return localisation; }
    public void setNom(String nom) { this.nom = nom; }
    public void setLocalisation(String localisation) { this.localisation = localisation; }
}
