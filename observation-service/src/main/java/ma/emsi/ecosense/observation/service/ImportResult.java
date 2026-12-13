package ma.emsi.ecosense.observation.service;

import ma.emsi.ecosense.observation.dto.ImportReportDto;
import ma.emsi.ecosense.observation.dto.ObservationDto;

import java.util.List;

/** Bilan renvoyé au client + mesures valides (publiées sur RabbitMQ après commit). */
public record ImportResult(ImportReportDto rapport, List<ObservationDto> mesuresValides) {
}
