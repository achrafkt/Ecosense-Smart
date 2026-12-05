package ma.emsi.ecosense.observation.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "import_batch")
public class ImportBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String nomFichier;
    private String capteurCode;
    private LocalDateTime dateImport;
    private int nbLignes;
    private int nbImportees;
    private int nbIncompletes;
    private int nbRejetees;
    private int nbDoublons;

    protected ImportBatch() {
    }

    public ImportBatch(String nomFichier, String capteurCode) {
        this.nomFichier = nomFichier;
        this.capteurCode = capteurCode;
        this.dateImport = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getNomFichier() { return nomFichier; }
    public String getCapteurCode() { return capteurCode; }
    public LocalDateTime getDateImport() { return dateImport; }
    public int getNbLignes() { return nbLignes; }
    public int getNbImportees() { return nbImportees; }
    public int getNbIncompletes() { return nbIncompletes; }
    public int getNbRejetees() { return nbRejetees; }
    public int getNbDoublons() { return nbDoublons; }

    public void setBilan(int lignes, int importees, int incompletes, int rejetees, int doublons) {
        this.nbLignes = lignes;
        this.nbImportees = importees;
        this.nbIncompletes = incompletes;
        this.nbRejetees = rejetees;
        this.nbDoublons = doublons;
    }
}
