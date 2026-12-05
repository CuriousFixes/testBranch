package io.curiousfixes.testbranch.spring.boot;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "migration_record")
public class MigrationRecord {
    @Id
    private Long id;

    private String value;

    protected MigrationRecord() {
    }

    public MigrationRecord(Long id, String value) {
        this.id = id;
        this.value = value;
    }

    public Long getId() {
        return id;
    }

    public String getValue() {
        return value;
    }
}
