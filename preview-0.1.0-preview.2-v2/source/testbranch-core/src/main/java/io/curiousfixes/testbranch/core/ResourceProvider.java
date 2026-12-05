package io.curiousfixes.testbranch.core;

@FunctionalInterface
public interface ResourceProvider {
    AutoCloseable acquire() throws Exception;
}
