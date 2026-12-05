package qualification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.exception.NotFoundException;
import io.curiousfixes.testbranch.kafka.KafkaTestBranch;
import io.curiousfixes.testbranch.postgres.PostgreSqlTestBranch;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Opt-in lost-handle regression against actual default-provider anonymous volumes. */
public final class OwnedVolumeCleanupProbe {
    public static void main(String[] args) throws Exception {
        Path output=Path.of(args[0]);
        if(Files.exists(output))throw new IllegalArgumentException("Retain the earlier attempt and choose a new output.");
        List<Map<String,Object>> rows=new ArrayList<>(); Exception first=null;
        for(String kind:List.of("postgres","kafka")) {
            var row=new LinkedHashMap<String,Object>();row.put("provider",kind);rows.add(row);
            try { verify(kind,row); row.put("passed",true); }
            catch(Exception failure) { row.put("passed",false);row.put("failureType",failure.getClass().getName());
                if(first==null)first=failure;else first.addSuppressed(failure); }
        }
        Files.createDirectories(output.toAbsolutePath().getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(),Map.of("complete",first==null,"results",rows));
        if(first!=null)throw first;
    }

    private static void verify(String kind,Map<String,Object> row) throws Exception {
        var docker=DockerClientFactory.instance().client();String daemon=docker.infoCmd().exec().getId();
        AutoCloseable owner=kind.equals("postgres")?PostgreSqlTestBranch.builder().start():KafkaTestBranch.builder().start();
        String id=null;List<com.github.dockerjava.api.command.InspectVolumeResponse> volumes=new ArrayList<>(); Exception primary=null;
        try {
            var field=owner.getClass().getDeclaredField("container");field.setAccessible(true);
            var container=(GenericContainer<?>)field.get(owner);id=container.getContainerId();
            var original=docker.inspectContainerCmd(id).exec();
            row.put("observedAt",Instant.now().toString());row.put("daemonId",daemon);row.put("containerId",id);
            row.put("imageId",original.getImageId());row.put("createdAt",original.getCreated());
            row.put("startedAt",original.getState().getStartedAt());row.put("status",original.getState().getStatus());
            row.put("creatorSession",original.getConfig().getLabels().get("org.testcontainers.sessionId"));
            row.put("publishedPorts",io.curiousfixes.testbranch.core.internal.DiagnosticEvidence.formatBindings(
                    original.getNetworkSettings().getPorts().getBindings(),binding->binding.getHostIp()+":"+binding.getHostPortSpec()));
            for(var mount:original.getMounts()) {
                String name=mount.getName();if(name==null)continue;
                if(!name.matches("[a-f0-9]{64}"))throw new IllegalStateException("Expected a default-provider anonymous mount.");
                var volume=docker.inspectVolumeCmd(name).exec();
                if(volume.getRawValues().get("CreatedAt")==null)throw new IllegalStateException("Volume incarnation unavailable.");
                volumes.add(volume);
            }
            if(volumes.isEmpty())throw new IllegalStateException("Default provider volume was not exercised.");
            row.put("ownedVolumes",volumes.stream().map(volume->Map.of("name",volume.getName(),
                    "createdAt",volume.getRawValues().get("CreatedAt"),"driver",volume.getDriver(),"mountpoint",volume.getMountpoint())).toList());
            // Model a failed removal after Testcontainers lost its public handle; manager retains its creation ID.
            var handle=GenericContainer.class.getDeclaredField("containerId");handle.setAccessible(true);handle.set(container,null);
            owner.close(); owner.close();
            try { docker.inspectContainerCmd(id).exec();throw new IllegalStateException("Owned container remains."); }
            catch(NotFoundException verifiedAbsent) { row.put("containerAbsent",true); }
            for(var volume:volumes) {
                try { docker.inspectVolumeCmd(volume.getName()).exec();
                    throw new IllegalStateException("Container cleanup reported success while its owned anonymous volume remains."); }
                catch(NotFoundException verifiedAbsent) { }
            }
            row.put("volumesAbsent",true);
        } catch(Exception failure) { primary=failure;throw failure; }
        finally {
            try {
            owner.close();
            // Recover negative controls using captured creator-container mounts and exact volume incarnations.
            // A name/prefix guess never authorizes removal; non-forced Docker removal refuses shared/in-use volumes.
            int recovered=0;
            for(var volume:volumes)try {
                var current=docker.inspectVolumeCmd(volume.getName()).exec();
                if(!daemon.equals(docker.infoCmd().exec().getId())
                        ||!Objects.equals(volume.getRawValues().get("CreatedAt"),current.getRawValues().get("CreatedAt"))
                        ||!Objects.equals(volume.getDriver(),current.getDriver())
                        ||!Objects.equals(volume.getMountpoint(),current.getMountpoint())
                        ||!Objects.equals(volume.getLabels(),current.getLabels())||!Objects.equals(volume.getOptions(),current.getOptions()))
                    throw new IllegalStateException("Owned volume incarnation differs; retain recovery record.");
                try { docker.inspectContainerCmd(id).exec();throw new IllegalStateException("Creator still exists; retain ownership."); }
                catch(NotFoundException verifiedAbsent) { }
                docker.removeVolumeCmd(volume.getName()).exec();recovered++;
            } catch(NotFoundException verifiedAbsent) { }
            row.put("explicitOwnedVolumeRecoveries",recovered);
            } catch(Exception cleanup) { if(primary==null)throw cleanup;else primary.addSuppressed(cleanup); }
        }
    }
}
