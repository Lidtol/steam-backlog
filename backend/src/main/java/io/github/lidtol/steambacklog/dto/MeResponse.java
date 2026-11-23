package io.github.lidtol.steambacklog.dto;

/** Quién ha iniciado sesión. Los dos campos son null si nadie. */
public record MeResponse(String steamid, String name) {}
