package io.github.lidtol.steambacklog;

import org.springframework.data.jpa.repository.JpaRepository;

interface ProfileRepo extends JpaRepository<Profile, String> {}
