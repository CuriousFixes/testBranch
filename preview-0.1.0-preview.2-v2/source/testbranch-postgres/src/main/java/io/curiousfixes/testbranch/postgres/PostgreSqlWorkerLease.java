package io.curiousfixes.testbranch.postgres;

import com.zaxxer.hikari.HikariDataSource;

import java.util.Objects;

public final class PostgreSqlWorkerLease implements AutoCloseable {
    private final PostgreSqlTestBranch owner;
    private final String workerName;
    private final String databaseName;
    private final String roleName;
    private final HikariDataSource dataSource;

    PostgreSqlWorkerLease(PostgreSqlTestBranch owner, String workerName,
                          String databaseName, String roleName,
                          HikariDataSource dataSource) {
        this.owner = Objects.requireNonNull(owner);
        this.workerName = Objects.requireNonNull(workerName);
        this.databaseName = Objects.requireNonNull(databaseName);
        this.roleName = Objects.requireNonNull(roleName);
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    public String workerName() {
        return workerName;
    }

    public String databaseName() {
        return databaseName;
    }

    public String roleName() {
        return roleName;
    }

    public String jdbcUrl() {
        return dataSource.getJdbcUrl();
    }

    public HikariDataSource dataSource() {
        return dataSource;
    }

    public boolean isClosed() {
        return dataSource.isClosed();
    }

    @Override
    public void close() {
        owner.closeLease(this);
    }
}
