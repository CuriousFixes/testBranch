package io.curiousfixes.testbranch.example;

import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlWorkerLease;

import java.sql.Connection;
import java.sql.Statement;

public final class PostgresExample {
    public static void main(String[] args) throws Exception {
        try (PostgreSqlTestBranch branch = PostgreSqlTestBranch.builder().start()) {
            branch.initializeBaseline("""
                    CREATE TABLE account (
                        id integer PRIMARY KEY,
                        value text NOT NULL
                    );
                    INSERT INTO account(id, value) VALUES (1, 'baseline');
                    """);

            try (PostgreSqlWorkerLease worker = branch.acquire("order-service-1")) {
                try (Connection connection = worker.dataSource().getConnection();
                     Statement statement = connection.createStatement()) {
                    connection.setAutoCommit(false);
                    statement.executeUpdate("UPDATE account SET value = 'committed' WHERE id = 1");
                    connection.commit();

                    try (var result = statement.executeQuery("SELECT value FROM account WHERE id = 1")) {
                        result.next();
                        System.out.println("Worker state: " + result.getString(1));
                    }
                }
            }
        }
    }

    private PostgresExample() {
    }
}
