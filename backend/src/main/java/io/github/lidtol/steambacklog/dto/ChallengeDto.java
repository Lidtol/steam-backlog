package io.github.lidtol.steambacklog.dto;

/**
 * Un reto del mes con su progreso. {@code label}: «Pasar 3 juegos». {@code progress}: lo conseguido en el mes según
 * las fotos diarias (puede pasar de {@code target}). {@code done}: si ya se ha cumplido.
 */
public record ChallengeDto(String month, String kind, String label, int target, int progress, boolean done) {}
