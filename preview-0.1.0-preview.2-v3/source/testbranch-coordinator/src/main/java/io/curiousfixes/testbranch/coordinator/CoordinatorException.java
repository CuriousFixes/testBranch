package io.curiousfixes.testbranch.coordinator;

public class CoordinatorException extends RuntimeException {
    public CoordinatorException(String message) {
        super(message);
    }

    public CoordinatorException(String message, Throwable cause) {
        super(message, cause);
    }
}
