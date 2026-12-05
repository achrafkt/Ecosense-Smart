package ma.emsi.ecosense.alert.repository;

import ma.emsi.ecosense.alert.domain.RegleAlerte;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RegleAlerteRepository extends JpaRepository<RegleAlerte, Long> {
    List<RegleAlerte> findByActiveTrue();
}
