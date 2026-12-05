package io.curiousfixes.testbranch.spring.boot;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MigrationRecordRepository extends JpaRepository<MigrationRecord, Long> {
}
