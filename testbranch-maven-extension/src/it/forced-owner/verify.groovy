// This guardian deliberately runs outside the terminated Maven owner JVM.
def marker=new File(basedir,"target/killed-owner.properties")
assert marker.isFile(): "Worker never reached deliberate owner termination"
def owner=new Properties();marker.withInputStream{owner.load(it)}
def run=new File(owner.discovery).parentFile.canonicalFile
def expectedParent=new File(System.getProperty("user.home"),".testbranch/coordinator").canonicalFile
assert run.parentFile==expectedParent && run.name.startsWith("run-")
assert new File(run,"owner.json").isFile(): "Missing owned infrastructure ledger"
def ownerProcess=ProcessHandle.of(owner.ownerPid.toLong())
if(ownerProcess.isPresent()) {
 assert ownerProcess.get().info().startInstant().isPresent(): "Cannot verify recorded owner process identity"
 assert ownerProcess.get().info().startInstant().get().toEpochMilli()==owner.ownerStartMillis.toLong(): "Owner PID was reused"
 assert !ownerProcess.get().isAlive(): "Coordinator owner survived forced termination"
}
assert !(new File(basedir,"target/testbranch-results").listFiles()?:[]): "Forced owner reported successful automatic cleanup"
def snapshot=new groovy.json.JsonSlurper().parse(new File(basedir,"target/guardian-ownership.json"))
assert new File(snapshot.runDirectory).canonicalFile==run: "Registered ownership belongs to a different run"
def registered=snapshot.containers
assert registered.size()>=4: "Missing PostgreSQL, Kafka and per-worker Redis registration"
assert registered.collect{it.id}.toSet().size()==registered.size()
registered.each{assert it.id==~ /[a-f0-9]{64}/; assert it.imageId==~ /sha256:[a-f0-9]{64}/; assert it.created; assert it.sessionId}
// Stop only fork processes whose identities were recorded by this consumer project.
def evidence=new File(basedir,"target/evidence/surefire")
(evidence.listFiles()?:[]).findAll{it.name.endsWith(".properties")}.each{f->
 def worker=new Properties();f.withInputStream{worker.load(it)}
 long pid=worker.pid.toLong()
 assert pid!=ProcessHandle.current().pid() && pid!=owner.ownerPid.toLong()
 ProcessHandle.of(pid).ifPresent{handle->
  assert handle.info().startInstant().isPresent()
  assert handle.info().startInstant().get().toEpochMilli()==worker.processStartMillis.toLong(): "Recorded worker PID was reused"
  handle.destroyForcibly()
  assert !handle.onExit().get(10,java.util.concurrent.TimeUnit.SECONDS).isAlive(): "Recorded worker survived termination"
 }
}
// API NotFound is verified absence. Transport/authorization failures are errors and retain the ledger.
if(System.getProperty("api.version")==null) System.setProperty("api.version","1.44")
def docker=org.testcontainers.DockerClientFactory.instance().client()
assert docker.infoCmd().exec().id==snapshot.daemonId: "Docker daemon identity changed; cleanup refused"
def verifyIdentity={record,state->
 assert state.id==record.id: "Container identity changed"
 assert state.imageId==record.imageId: "Recorded image identity changed"
 assert state.created==record.created: "Recorded container creation identity changed"
 assert state.config.labels['org.testcontainers.sessionId']==record.sessionId: "Recorded creator session changed"
}
int observed=0
registered.each{record->
 try { verifyIdentity(record,docker.inspectContainerCmd(record.id).exec());observed++ }
 catch(com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
}
assert observed>=3: "Expected the killed owner's PostgreSQL, Kafka and active Redis to remain observable"
// Reinspect each canonical registered ID immediately before removal; retain evidence on every error.
registered.each{record->
 try {
  verifyIdentity(record,docker.inspectContainerCmd(record.id).exec())
  docker.removeContainerCmd(record.id).withForce(true).withRemoveVolumes(true).exec()
 } catch(com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { }
}
registered.each{record->
 boolean absent=false
 try { docker.inspectContainerCmd(record.id).exec() }
 catch(com.github.dockerjava.api.exception.NotFoundException verifiedAbsent) { absent=true }
 assert absent: "Guardian cleanup did not remove registered container"
}
assert !new File(run,"coordinator.json").exists() || new File(run,"coordinator.json").delete(): "Exact descriptor removal failed"
new File(basedir,"target/guardian-cleanup.txt").text="Explicit parent guardian verified ${registered.size()} registered full IDs with daemon/image/creation/session binding; automatic SIGKILL cleanup is unsupported.\n"
return true
