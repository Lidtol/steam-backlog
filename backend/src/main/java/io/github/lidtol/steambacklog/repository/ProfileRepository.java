package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Profile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProfileRepository extends JpaRepository<Profile, String> {}
