package io.curiousfixes.testbranch.postgres;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class PostgreSqlCleanupExceptionRetentionIT {
    private static boolean contains(Throwable root, Throwable target) {
        var seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());var pending=new ArrayDeque<Throwable>();pending.add(root);
        while(!pending.isEmpty()) {var next=pending.removeFirst();if(next==target)return true;if(!seen.add(next))continue;
            if(next.getCause()!=null)pending.add(next.getCause());pending.addAll(List.of(next.getSuppressed()));}
        return false;
    }
    @Test void repeatedDatabaseCleanupDoesNotGrowTheBackendOwnedSQLException() throws Exception {
        var armed=new AtomicBoolean();var database=new AtomicReference<String>();
        var original=new SQLException("controlled reusable DROP failure", "08006",728);
        var owner=PostgreSqlTestBranch.builder().adminStatements((statement,sql)->{
            if(armed.get()&&sql.startsWith("DROP DATABASE")&&sql.contains(database.get()))throw original;
            statement.execute(sql);
        }).start();
        var docker=org.testcontainers.DockerClientFactory.instance().client();String id=owner.containerId();
        var state=docker.inspectContainerCmd(id).exec();var volumes=state.getMounts().stream().map(m->m.getName()).filter(Objects::nonNull).toList();
        var evidence=new Properties();evidence.setProperty("containerId",id);evidence.setProperty("imageId",state.getImageId());
        evidence.setProperty("daemonId",docker.infoCmd().exec().getId());evidence.setProperty("volumes",String.join(",",volumes));
        try(var output=Files.newBufferedWriter(Path.of("target/postgres-retention-owned.properties"))){evidence.store(output,"Controlled immutable PostgreSQL ownership");}
        try {
            owner.initializeBaseline("CREATE TABLE retention_probe(id integer PRIMARY KEY)");var lease=owner.acquire("retained-cause");
            database.set(lease.databaseName());armed.set(true);
            for(int attempt=0;attempt<100;attempt++) {
                var failure=assertThrows(PostgreSqlTestBranchException.class,lease::close);
                assertTrue(contains(failure,original),"Preserve the exact original backend cause in the chain");
                var sql=assertInstanceOf(SQLException.class,failure.getCause());assertEquals("08006",sql.getSQLState());assertEquals(728,sql.getErrorCode());
                assertTrue(lease.isClosed(),"Pool closure is separate from pending database cleanup");assertTrue(owner.databaseExistsForTest(database.get()));assertTrue(owner.roleExistsForTest(lease.roleName()));
            }
            assertEquals(0,original.getSuppressed().length,"Provider diagnostics must not mutate the backend-owned SQL cause");
            armed.set(false);lease.close();assertTrue(lease.isClosed());assertFalse(owner.databaseExistsForTest(database.get()));
        } finally {
            armed.set(false);owner.close();owner.close();
            assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,()->docker.inspectContainerCmd(id).exec());
            for(String volume:volumes)assertThrows(com.github.dockerjava.api.exception.NotFoundException.class,()->docker.inspectVolumeCmd(volume).exec());
            assertEquals(evidence.getProperty("daemonId"),docker.infoCmd().exec().getId());
            evidence.setProperty("containerAbsent","true");evidence.setProperty("volumesAbsent","true");
            try(var output=Files.newBufferedWriter(Path.of("target/postgres-retention-owned.properties"))){evidence.store(output,"Exact owned database/container cleanup verified");}
        }
    }
}
