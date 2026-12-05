package ma.emsi.ecosense.prediction.repository;

import ma.emsi.ecosense.prediction.domain.ModeleIA;
import ma.emsi.ecosense.prediction.domain.Prevision;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface PrevisionRepository extends JpaRepository<Prevision, Long> {

    List<Prevision> findByCapteurCodeAndModeleOrderByDateEmissionDesc(String capteurCode, ModeleIA modele, Pageable page);

    List<Prevision> findByCapteurCodeOrderByDateEmissionDesc(String capteurCode, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ValeurPrevue v where v.prevision.id in (select p.id from Prevision p where p.capteurCode = :c "
            + "and p.modele = :m and p.dateEmission between :d and :f)")
    int deleteValeurs(@Param("c") String c, @Param("m") ModeleIA m, @Param("d") LocalDateTime d, @Param("f") LocalDateTime f);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Prevision p where p.capteurCode = :c and p.modele = :m and p.dateEmission between :d and :f")
    int deletePrevisions(@Param("c") String c, @Param("m") ModeleIA m, @Param("d") LocalDateTime d, @Param("f") LocalDateTime f);
}
