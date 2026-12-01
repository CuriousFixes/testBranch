package io.curiousfixes.testbranch.redis;

public class RedisTestBranchException extends RuntimeException {
    public RedisTestBranchException(String message) {
        super(message);
    }

    public RedisTestBranchException(String message, Throwable cause) {
        super(message, cause);
    }
}
