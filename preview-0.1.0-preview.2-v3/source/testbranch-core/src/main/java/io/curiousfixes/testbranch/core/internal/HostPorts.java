package io.curiousfixes.testbranch.core.internal;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Docker owns allocation inside a host-safe range; no host-only exact-port guess or startup retry. */
public final class HostPorts {
    public record Range(int first, int last) {
        public Range { if (first < 1 || last < first || last > 65535) throw new IllegalArgumentException("Invalid TCP range."); }
        public boolean contains(int port) { return port >= first && port <= last; }
    }
    public static void withAvailableRange(int count, Consumer<Range> configure) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Allocate 1..64 TCP ports.");
        try {
            Set<Integer> occupied = new HashSet<>(); var exclusions = new ArrayList<Range>();
            if (System.getProperty("os.name").startsWith("Windows")) {
                String system = Objects.requireNonNull(System.getenv("SystemRoot"), "SystemRoot");
                Path binaries = Path.of(system, "System32");
                if (!binaries.isAbsolute()) throw new IOException("Windows system directory must be absolute.");
                String tcp = command(binaries.resolve("netstat.exe"), "-an", "-p", "tcp");
                for (String line : tcp.lines().toList()) {
                    String[] fields = line.strip().split("\\s+");
                    if (fields.length > 1 && fields[0].equals("TCP"))
                        occupied.add(Integer.parseInt(fields[1].substring(fields[1].lastIndexOf(':') + 1)));
                }
                String excluded = command(binaries.resolve("netsh.exe"), "interface", "ipv4", "show", "excludedportrange", "protocol=tcp");
                var row = Pattern.compile("^\\s*([0-9]+)\\s+([0-9]+)\\s*\\*?\\s*$");
                for (String line : excluded.lines().toList()) {
                    var match = row.matcher(line);
                    if (match.matches()) exclusions.add(new Range(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2))));
                }
                String dynamic = command(binaries.resolve("netsh.exe"), "interface", "ipv4", "show", "dynamicport", "tcp");
                var number = Pattern.compile("[:\uFF1A]\\s*([0-9]+)\\s*$");
                var values = new ArrayList<Integer>();
                for (String line : dynamic.lines().toList()) {
                    var match = number.matcher(line); if (match.find()) values.add(Integer.parseInt(match.group(1)));
                }
                if (values.size() != 2) throw new IOException("Cannot establish the native TCP dynamic-port range.");
                exclusions.add(new Range(values.get(0), Math.addExact(values.get(0), values.get(1) - 1)));
            }
            configure.accept(selectRange(occupied, exclusions, count));
        } catch (IOException failure) { throw new UncheckedIOException("Cannot establish a host-safe Docker allocation range.", failure); }
    }
    /** Below the qualified engines' default ephemeral range; native Windows dynamic/reserved ports are also excluded. */
    public static Range selectRange(Set<Integer> occupied, List<Range> exclusions, int count) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Allocate 1..64 TCP ports.");
        int start = -1, bestStart = -1, bestLength = 0;
        for (int port = 10240; port <= 32768; port++) {
            final int candidate = port;
            boolean available = port < 32768 && !occupied.contains(port) && exclusions.stream().noneMatch(range -> range.contains(candidate));
            if (available) { if (start < 0) start = port; }
            else if (start >= 0) {
                int length = port - start;
                if (length > bestLength) { bestStart = start; bestLength = length; }
                start = -1;
            }
        }
        if (bestLength < count) throw new IllegalStateException("No sufficiently large host-safe Docker port range remains.");
        return new Range(bestStart, bestStart + bestLength - 1);
    }
    private static String command(Path executable, String... arguments) throws IOException {
        if (!Files.isRegularFile(executable)) throw new IOException("Required Windows network inventory executable is unavailable.");
        var args = new ArrayList<String>(); args.add(executable.toString()); args.addAll(List.of(arguments));
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        var reader = CompletableFuture.supplyAsync(() -> {
            try { return process.getInputStream().readNBytes(1_048_577); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        });
        IOException primary = null;
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Windows network inventory command timed out.");
            byte[] bytes = reader.get(2, TimeUnit.SECONDS);
            if (process.exitValue() != 0 || bytes.length > 1_048_576)
                throw new IOException("Windows network inventory failed; exit=" + process.exitValue());
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt(); primary = new IOException("Interrupted during native TCP inventory.", failure); throw primary;
        } catch (ExecutionException | TimeoutException failure) { primary = new IOException("Cannot read native TCP inventory.", failure); throw primary; }
        catch (IOException failure) { primary = failure; throw failure; }
        finally {
            if (process.isAlive()) process.destroyForcibly();
            try { process.getInputStream().close(); }
            catch (IOException cleanup) { if (primary == null) throw cleanup; else primary.addSuppressed(cleanup); }
            finally { reader.cancel(true); }
        }
    }
    private HostPorts() { }
}
