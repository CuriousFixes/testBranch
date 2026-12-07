// This guardian deliberately runs outside the terminated Maven owner JVM.
def marker=new File(basedir,"target/killed-owner.properties")
assert marker.isFile(): "Worker never reached deliberate owner termination"
def owner=new Properties();marker.withInputStream{owner.load(it)}
def run=new File(owner.discovery).parentFile.canonicalFile
def expectedParent=new File(System.getProperty("user.home"),".testbranch/coordinator").canonicalFile
assert run.parentFile==expectedParent && run.name.startsWith("run-")
assert new File(run,"owner.json").isFile(): "Missing owned infrastructure ledger"
def ownerProcess=ProcessHandle.of(owner.ownerPid.toLong())
def observation=[javaVersion:System.getProperty("java.version"),os:System.getProperty("os.name"),workers:[]]
def observeProcess={pid,handle->
 def row=[pid:pid,present:handle.isPresent()]
 if(handle.isPresent()) {
  row.alive=handle.get().isAlive()
  row.startMillis=handle.get().info().startInstant().map{it.toEpochMilli()}.orElse(null)
 }
 def stat=new File("/proc/${pid}/stat")
 if(stat.isFile()) {
  try {
   if(stat.length()>4096) throw new IOException("Oversized process observation")
   def text=stat.text
   if(text.length()>4096) throw new IOException("Oversized process observation")
   def fields=text.substring(text.lastIndexOf(')')+2).split(' ')
   row.linuxState=fields[0];row.parentPid=fields[1];row.startTicks=fields[19]
  } catch(Exception unavailable) {row.observationFailureType=unavailable.class.name}
 }
 row
}
def saveObservation={new File(basedir,"target/guardian-process-observation.json").text=groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(observation))}
observation.owner=observeProcess(owner.ownerPid.toLong(),ownerProcess);saveObservation()
if(ownerProcess.isPresent()) {
 assert !ownerProcess.get().isAlive(): "Coordinator owner survived forced termination"
 // Exited handles may lose metadata. No process action is taken against an exited handle.
 def started=ownerProcess.get().info().startInstant()
 if(started.isPresent()) assert started.get().toEpochMilli()==owner.ownerStartMillis.toLong(): "Owner PID was reused"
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
  observation.workers.add(observeProcess(pid,Optional.of(handle)));saveObservation()
  if(handle.isAlive()) {
   def started=handle.info().startInstant()
   assert started.isPresent(): "Cannot verify a live worker identity; termination refused"
   assert started.get().toEpochMilli()==worker.processStartMillis.toLong(): "Recorded worker PID was reused"
   handle.destroyForcibly()
   assert !handle.onExit().get(10,java.util.concurrent.TimeUnit.SECONDS).isAlive(): "Recorded worker survived termination"
  }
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
