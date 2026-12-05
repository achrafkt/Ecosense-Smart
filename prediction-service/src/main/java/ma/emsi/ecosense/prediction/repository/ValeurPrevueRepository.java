package ma.emsi.ecosense.prediction.repository;

import ma.emsi.ecosense.prediction.domain.ModeleIA;
import ma.emsi.ecosense.prediction.domain.ValeurPrevue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ValeurPrevueRepository extends JpaRepository<ValeurPrevue, Long> {

    @Query("select v from ValeurPrevue v join fetch v.prevision p where p.capteurCode = :c and p.modele = :m "
            + "and v.horizonH = :h and v.cible between :d and :f order by v.cible asc, p.dateCalcul asc")
    List<ValeurPrevue> valeurs(@Param("c") String capteurCode, @Param("m") ModeleIA modele, @Param("h") int horizon,
                               @Param("d") LocalDateTime debut, @Param("f") LocalDateTime fin);
}
