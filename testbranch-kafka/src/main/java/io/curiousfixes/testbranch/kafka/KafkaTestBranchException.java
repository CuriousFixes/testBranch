package io.curiousfixes.testbranch.kafka;

public class KafkaTestBranchException extends RuntimeException {
    public KafkaTestBranchException(String message) {
        super(message);
    }

    public KafkaTestBranchException(String message, Throwable cause) {
        super(message, cause);
    }
}
