package io.curiousfixes.testbranch.postgres;

public class PostgreSqlTestBranchException extends RuntimeException {
    public PostgreSqlTestBranchException(String message) {
        super(message);
    }

    public PostgreSqlTestBranchException(String message, Throwable cause) {
        super(message, cause);
    }
}
