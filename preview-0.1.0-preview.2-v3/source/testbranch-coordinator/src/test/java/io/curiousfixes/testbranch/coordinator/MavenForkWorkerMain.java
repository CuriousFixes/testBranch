package io.curiousfixes.testbranch.coordinator;

public final class MavenForkWorkerMain {
    public static void main(String[] args) {
        System.out.println("PID=" + ProcessHandle.current().pid());
        System.out.flush();
    }

    private MavenForkWorkerMain() {
    }
}
