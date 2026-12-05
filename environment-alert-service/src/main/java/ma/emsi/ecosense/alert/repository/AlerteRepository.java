package ma.emsi.ecosense.alert.repository;

import ma.emsi.ecosense.alert.domain.Alerte;
import ma.emsi.ecosense.alert.domain.TypeRegle;
import ma.emsi.ecosense.alert.domain.Variable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface AlerteRepository extends JpaRepository<Alerte, Long>, JpaSpecificationExecutor<Alerte> {

    boolean existsByCapteurCodeAndHorodatageAndVariableAndType(String capteurCode, LocalDateTime horodatage,
                                                               Variable variable, TypeRegle type);

    @Query("select a.statut, count(a) from Alerte a group by a.statut")
    List<Object[]> countByStatut();

    @Query("select a.type, count(a) from Alerte a group by a.type")
    List<Object[]> countByType();

    @Query("select a.severite, count(a) from Alerte a group by a.severite")
    List<Object[]> countBySeverite();

    @Query("select a.variable, count(a) from Alerte a group by a.variable")
    List<Object[]> countByVariable();
}
