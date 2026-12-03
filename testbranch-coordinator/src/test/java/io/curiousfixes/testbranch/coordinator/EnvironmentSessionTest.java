package io.curiousfixes.testbranch.coordinator;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class EnvironmentSessionTest {
    @TempDir Path temp;
    @Test void interruptedAcquisitionPreservesIdentityWithoutRetryingInterruptedThread() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        var received=new java.util.concurrent.CountDownLatch(1);var resume=new java.util.concurrent.CountDownLatch(1);
        AtomicReference<Protocol.Acquire> reserved=new AtomicReference<>();AtomicInteger calls=new AtomicInteger();
        server.createContext("/acquire",exchange->{
            var request=Protocol.decode(exchange.getRequestBody().readAllBytes(),Protocol.Acquire.class);
            if(reserved.get()==null)reserved.set(request);else assertEquals(reserved.get(),request);
            if(calls.incrementAndGet()==1){received.countDown();try{resume.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}}
            byte[] body=Protocol.encode(new RemoteWorkerLease(request.requestId(),request.workerName(),"db","role","jdbc","user","secret","token",request.processId(),request.processStartMillis(),1,
                    new RemoteWorkerLease.Environment(null,Map.of(),null,null,null,0))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try{exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);}catch(java.io.IOException disconnected){}finally{exchange.close();}
        });
        server.createContext("/release",exchange->{exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(200,-1);exchange.close();});server.start();
        Path discovery=PrivateFiles.runDirectory(temp).resolve("coordinator.json");
        PrivateFiles.writeAtomic(discovery,Protocol.encode(new Protocol.Discovery("http://127.0.0.1:"+server.getAddress().getPort(),"token")));
        String previous=System.getProperty("testbranch.discoveryFile");System.setProperty("testbranch.discoveryFile",discovery.toString());
        AtomicReference<Throwable> outcome=new AtomicReference<>();AtomicBoolean interrupted=new AtomicBoolean();
        Thread worker=new Thread(()->{try(var session=EnvironmentSession.open(EnvironmentSessionTest.class,"/environment-session-baseline.sql",new String[0],false)){
            outcome.set(new AssertionError("Interrupted acquisition unexpectedly succeeded"));
        }catch(Throwable failure){outcome.set(failure);interrupted.set(Thread.currentThread().isInterrupted());}});
        try{
            worker.start();assertTrue(received.await(5,java.util.concurrent.TimeUnit.SECONDS));worker.interrupt();worker.join(5000);
            assertFalse(worker.isAlive());assertTrue(interrupted.get());assertEquals(1,calls.get());
            var pending=assertInstanceOf(EnvironmentSession.PendingAcquisitionException.class,outcome.get());resume.countDown();
            try(var client=CoordinatorClient.fromDiscovery(discovery)){var recovered=pending.recover(client);assertEquals(reserved.get().requestId(),recovered.requestId());client.release(recovered);}
            assertEquals(2,calls.get());
        }finally{resume.countDown();worker.interrupt();worker.join(5000);server.stop(0);if(previous==null)System.clearProperty("testbranch.discoveryFile");else System.setProperty("testbranch.discoveryFile",previous);}
    }
    @Test void exhaustedTransportRetriesExposeARecoverableRequestIdentity() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        AtomicBoolean respond=new AtomicBoolean();
        Set<String> identities=java.util.concurrent.ConcurrentHashMap.newKeySet();
        server.createContext("/acquire",exchange->{
            var request=Protocol.decode(exchange.getRequestBody().readAllBytes(),Protocol.Acquire.class);identities.add(request.requestId());
            if(!respond.get()){exchange.close();return;}
            byte[] body=Protocol.encode(new RemoteWorkerLease(request.requestId(),request.workerName(),"db","role","jdbc","user","secret","token",request.processId(),request.processStartMillis(),1,
                    new RemoteWorkerLease.Environment(null,Map.of(),null,null,null,0))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.createContext("/release",exchange->{exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(200,-1);exchange.close();});server.start();
        Path discovery=PrivateFiles.runDirectory(temp).resolve("coordinator.json");
        PrivateFiles.writeAtomic(discovery,Protocol.encode(new Protocol.Discovery("http://127.0.0.1:"+server.getAddress().getPort(),"token")));
        String previous=System.getProperty("testbranch.discoveryFile");System.setProperty("testbranch.discoveryFile",discovery.toString());
        try{
            var pending=assertThrows(EnvironmentSession.PendingAcquisitionException.class,
                    ()->EnvironmentSession.open(getClass(),"/environment-session-baseline.sql",new String[0],false));
            respond.set(true);
            try(var client=CoordinatorClient.fromDiscovery(discovery)){
                var recovered=pending.recover(client);assertEquals(pending.requestId(),recovered.requestId());client.release(recovered);
            }
            assertEquals(Set.of(pending.requestId()),identities);
        }finally{server.stop(0);if(previous==null)System.clearProperty("testbranch.discoveryFile");else System.setProperty("testbranch.discoveryFile",previous);}
    }
    @Test void lostAcquireResponseRetriesTheSameRequestAndReturnsOneLease() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        AtomicReference<Protocol.Acquire> reserved = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/acquire", exchange -> {
            var request = Protocol.decode(exchange.getRequestBody().readAllBytes(),Protocol.Acquire.class);
            if (reserved.get() == null) reserved.set(request); else assertEquals(reserved.get(),request);
            if(calls.incrementAndGet()==1){exchange.close();return;}
            byte[] body = Protocol.encode(new RemoteWorkerLease(request.requestId(),request.workerName(),"db","role","jdbc","user","secret","token",request.processId(),request.processStartMillis(),1,
                    new RemoteWorkerLease.Environment(null,Map.of(),null,null,null,0))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.createContext("/release", exchange -> {exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(200,-1);exchange.close();});
        server.start();
        Path directory = PrivateFiles.runDirectory(temp);
        Path discovery = directory.resolve("coordinator.json");
        PrivateFiles.writeAtomic(discovery,Protocol.encode(new Protocol.Discovery("http://127.0.0.1:"+server.getAddress().getPort(),"token")));
        String previous = System.getProperty("testbranch.discoveryFile");
        System.setProperty("testbranch.discoveryFile",discovery.toString());
        try(var session=EnvironmentSession.open(getClass(),"/environment-session-baseline.sql",new String[0],false)){
            assertEquals(reserved.get().requestId(),session.lease().requestId());
            assertEquals(2,calls.get());
            assertNotNull(reserved.get().baselineSha256());
        }finally{
            if(previous==null)System.clearProperty("testbranch.discoveryFile");else System.setProperty("testbranch.discoveryFile",previous);
            server.stop(0);
        }
    }
    @Test void failedStartupOwnerCleanupHasAPublicRetryRoute() throws Exception {
        String previous=System.getProperty("testbranch.discoveryFile");System.clearProperty("testbranch.discoveryFile");
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        server.createContext("/acquire",exchange->{exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(503,-1);exchange.close();});server.start();
        AtomicInteger closes=new AtomicInteger();
        try {
            assertThrows(CoordinatorException.class,()->EnvironmentSession.open(getClass(),"/environment-session-baseline.sql",new String[0],false,
                    (sql,topics,redis)->new EnvironmentSession.LocalOwner(
                            ()->new CoordinatorClient("http://127.0.0.1:"+server.getAddress().getPort(),"token"),
                            ()->{if(closes.incrementAndGet()==1)throw new IllegalStateException("injected cleanup failure");server.stop(0);})));
            assertEquals(1,EnvironmentSession.pendingLocalOwnerIds().size());
            EnvironmentSession.retryPendingLocalCleanup();
            assertEquals(2,closes.get());assertTrue(EnvironmentSession.pendingLocalOwnerIds().isEmpty());
        }finally{
            server.stop(0);EnvironmentSession.retryPendingLocalCleanup();
            if(previous!=null)System.setProperty("testbranch.discoveryFile",previous);
        }
    }
}
