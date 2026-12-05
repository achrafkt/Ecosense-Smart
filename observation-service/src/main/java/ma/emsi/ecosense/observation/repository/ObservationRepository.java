package ma.emsi.ecosense.observation.repository;

import ma.emsi.ecosense.observation.domain.Capteur;
import ma.emsi.ecosense.observation.domain.Observation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ObservationRepository extends JpaRepository<Observation, Long> {

    Optional<Observation> findTopByCapteurOrderByHorodatageDesc(Capteur capteur);

    List<Observation> findByCapteurAndHorodatageBetweenOrderByHorodatageAsc(
            Capteur capteur, LocalDateTime debut, LocalDateTime fin);

    @Query("select o.horodatage from Observation o where o.capteur = :capteur and o.horodatage between :debut and :fin")
    List<LocalDateTime> findHorodatages(@Param("capteur") Capteur capteur,
                                        @Param("debut") LocalDateTime debut,
                                        @Param("fin") LocalDateTime fin);
}
