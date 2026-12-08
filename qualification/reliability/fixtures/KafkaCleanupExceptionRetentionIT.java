package io.curiousfixes.testbranch.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class KafkaCleanupExceptionRetentionIT {
    private static boolean contains(Throwable root, Throwable target) {
        var seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());var pending=new ArrayDeque<Throwable>();pending.add(root);
        while(!pending.isEmpty()) {var next=pending.removeFirst();if(next==target)return true;if(!seen.add(next))continue;
            if(next.getCause()!=null)pending.add(next.getCause());pending.addAll(List.of(next.getSuppressed()));}
        return false;
    }
    @Test void repeatedAdminFailuresPreserveBothCausesWithoutMutatingEitherGraph() throws Exception {
        var armed=new AtomicBoolean();var original=new IllegalStateException("controlled reusable topic deletion failure");
        var shutdown=new IllegalStateException("controlled reusable admin shutdown failure");
        var branch=KafkaTestBranch.builder().adminFactory(properties -> {
            var actual=Admin.create(properties);
            return (Admin)Proxy.newProxyInstance(Admin.class.getClassLoader(),new Class<?>[]{Admin.class},(proxy,method,args)->{
                if(armed.get()&&method.getName().equals("deleteTopics"))throw original;
                Object result;
                try {result=method.invoke(actual,args);}catch(InvocationTargetException failure){throw failure.getCause();}
                if(armed.get()&&method.getName().equals("close"))throw shutdown;
                return result;
            });
        }).start();
        var docker=org.testcontainers.DockerClientFactory.instance().client();String id=branch.containerId();
        var state=docker.inspectContainerCmd(id).exec();var volumes=state.getMounts().stream().map(m->m.getName()).filter(Objects::nonNull).toList();
        var evidence=new Properties();evidence.setProperty("containerId",id);evidence.setProperty("imageId",state.getImageId());
        evidence.setProperty("daemonId",docker.infoCmd().exec().getId());evidence.setProperty("volumes",String.join(",",volumes));
        try(var output=Files.newBufferedWriter(Path.of("target/kafka-retention-owned.properties"))){evidence.store(output,"Controlled immutable broker ownership");}
        try {
            var lease=branch.acquire("retained-cause", "orders");armed.set(true);KafkaTestBranchException last=null;
            for(int attempt=0;attempt<100;attempt++) {
                last=assertThrows(KafkaTestBranchException.class,lease::close);assertSame(original,last.getCause());
                assertTrue(contains(last,shutdown),"Secondary admin failure must remain visible");
                assertTrue(lease.isCleanupPending());assertTrue(branch.unresolvedRequestIds().contains(lease.requestId()));
            }
            assertEquals(0,original.getSuppressed().length,"Aggregation must not grow the backend-owned original across retries");
            assertEquals(0,shutdown.getSuppressed().length);
            assertTrue(List.of(last.getSuppressed()).contains(shutdown),"Keep secondary failures on the fresh aggregate");
            armed.set(false);lease.close();assertTrue(lease.isClosed());
        } finally {
            armed.set(false);branch.close();branch.close();
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,()->docker.inspectContainerCmd(id).exec());
            for(String volume:volumes)assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,()->docker.inspectVolumeCmd(volume).exec());
            assertEquals(evidence.getProperty("daemonId"),docker.infoCmd().exec().getId());
            evidence.setProperty("containerAbsent","true");evidence.setProperty("volumesAbsent","true");
            try(var output=Files.newBufferedWriter(Path.of("target/kafka-retention-owned.properties"))){evidence.store(output,"Exact broker cleanup verified");}
        }
    }
}
