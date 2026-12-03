// This guardian deliberately runs outside the terminated Maven owner JVM.
def marker=new File(basedir,"target/killed-owner.properties")
assert marker.isFile(): "Worker never reached deliberate owner termination"
def owner=new Properties();marker.withInputStream{owner.load(it)}
def run=new File(owner.discovery).parentFile.canonicalFile
def expectedParent=new File(System.getProperty("user.home"),".testbranch/coordinator").canonicalFile
assert run.parentFile==expectedParent && run.name.startsWith("run-")
assert new File(run,"owner.json").isFile(): "Missing owned infrastructure ledger"
def ownerProcess=ProcessHandle.of(owner.ownerPid.toLong())
if(ownerProcess.isPresent()) assert !ownerProcess.get().isAlive(): "Coordinator owner survived forced termination"
assert !(new File(basedir,"target/testbranch-results").listFiles()?:[]): "Forced owner reported successful automatic cleanup"
def ids=[] as Set
def manifestFiles=(run.listFiles()?:[]).findAll{it.name=="owner.json" || it.name.startsWith("lease-")}
manifestFiles.each{f->
 def matcher=f.text =~ /"(?:postgresContainerId|kafkaContainerId|redisContainerId)"\s*:\s*"([a-f0-9]{64})"/
 matcher.each{match->ids.add(match[1])}
}
assert ids.size()>=4: "Missing PostgreSQL, Kafka and per-worker Redis ownership evidence"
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
 }
}
int observed=0
try {
 ids.each{id->
  def inspect=new ProcessBuilder("docker","inspect","--format","{{.Id}}",id).redirectErrorStream(true).start()
  assert inspect.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)
  if(inspect.exitValue()==0){assert inspect.inputStream.text.trim()==id;observed++}
 }
 assert observed==ids.size(): "Expected owned infrastructure to remain observable after SIGKILL"
} finally {
 ids.each{id->
  def remove=new ProcessBuilder("docker","rm","--force","--volumes",id).redirectErrorStream(true).start()
  assert remove.waitFor(20,java.util.concurrent.TimeUnit.SECONDS)
  assert remove.exitValue()==0: remove.inputStream.text
 }
 new File(run,"coordinator.json").delete()
}
ids.each{id->
 def inspect=new ProcessBuilder("docker","inspect",id).redirectErrorStream(true).start()
 assert inspect.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)
 assert inspect.exitValue()!=0: "Guardian cleanup did not remove owned container"
}
new File(basedir,"target/guardian-cleanup.txt").text="External guardian recovered ${ids.size()} explicitly owned containers; automatic SIGKILL cleanup is unsupported.\n"
return true
