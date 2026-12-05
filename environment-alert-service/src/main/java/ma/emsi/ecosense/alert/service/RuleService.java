package ma.emsi.ecosense.alert.service;

import ma.emsi.ecosense.alert.config.ThresholdsLoader;
import ma.emsi.ecosense.alert.domain.RegleAlerte;
import ma.emsi.ecosense.alert.dto.RegleDto;
import ma.emsi.ecosense.alert.dto.RegleUpdateDto;
import ma.emsi.ecosense.alert.repository.RegleAlerteRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class RuleService {

    private final RegleAlerteRepository regles;
    private final ThresholdsLoader loader;

    public RuleService(RegleAlerteRepository regles, ThresholdsLoader loader) {
        this.regles = regles;
        this.loader = loader;
    }

    @Transactional(readOnly = true)
    public List<RegleDto> lister() {
        return regles.findAll().stream().map(RegleDto::from).toList();
    }

    @Transactional
    public RegleDto modifier(Long id, RegleUpdateDto u) {
        RegleAlerte r = regles.findById(id).orElseThrow(() -> new NotFoundException("Règle " + id + " introuvable"));
        if (u.seuilMin() != null) r.setSeuilMin(u.seuilMin());
        if (u.seuilMax() != null) r.setSeuilMax(u.seuilMax());
        if (u.dureeH() != null) {
            if (u.dureeH() < 2) throw new IllegalArgumentException("dureeH doit être au moins 2");
            r.setDureeH(u.dureeH());
        }
        if (u.active() != null) r.setActive(u.active());
        if (r.getSeuilMin() != null && r.getSeuilMax() != null && r.getSeuilMin() > r.getSeuilMax()) {
            throw new IllegalArgumentException("seuilMin doit être inférieur à seuilMax");
        }
        return RegleDto.from(r);
    }

    public List<RegleDto> recharger() {
        return loader.recharger().stream().map(RegleDto::from).toList();
    }
}
