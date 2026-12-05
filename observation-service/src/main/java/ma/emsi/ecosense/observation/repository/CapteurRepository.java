package ma.emsi.ecosense.observation.repository;

import ma.emsi.ecosense.observation.domain.Capteur;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CapteurRepository extends JpaRepository<Capteur, Long> {
    Optional<Capteur> findByCode(String code);
}
