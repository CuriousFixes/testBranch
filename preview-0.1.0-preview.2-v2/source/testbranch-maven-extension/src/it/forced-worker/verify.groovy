import java.util.Properties
def summary = new Properties()
def results = (new File(basedir, "target/testbranch-results").listFiles() ?: []).findAll { it.name.endsWith(".properties") }
assert results.size() == 1: "Missing or stale session result"
def result = results.first()
assert result.isFile(): "Maven session owner did not publish cleanup evidence"
result.withInputStream { summary.load(it) }
assert summary.cleanup == "verified"
def run = new File(summary.manifestDirectory)
assert !new File(run, "coordinator.json").exists(): "Bootstrap secret survived build"
assert !(run.listFiles() ?: []).any { it.name.startsWith("lease-") }: "Unresolved resources"
// TCP ports may be reused after release; immutable containers and server incarnations must differ.
def phases = ["surefire", "failsafe"]
def all = []
phases.each { phase ->
 def dir = new File(basedir, "target/evidence/" + phase)
 def files = (dir.listFiles() ?: []).findAll { it.name.endsWith(".properties") }
 if (new File(basedir, "expected-surefire-failure").exists() && phase == "failsafe") { assert files.isEmpty(); return }
 assert files.size() == 4: "Missing actual fork evidence for " + phase
 def rows = files.collect { f -> def p = new Properties(); f.withInputStream { p.load(it) }; p }
 def forks = new File(basedir, "fork-count").text.trim().toInteger()
 assert rows.collect { it.pid }.toSet().size() == forks: "Fork count mismatch"
 assert !rows.any { it.pid == summary.ownerPid }: "Worker ran in Maven owner JVM"
 ["database","topic","group","redisContainerId","redisRunId"].each { key -> assert rows.collect { it[key] }.toSet().size() == 4: key + " collision" }
 all.addAll(rows)
}
assert all.collect { it.server }.toSet().size() == 1: "PostgreSQL not shared"
assert all.collect { it.broker }.toSet().size() == 1: "Kafka not shared"
["database","topic","group","redisContainerId","redisRunId"].each { key -> assert all.collect { it[key] }.toSet().size() == all.size(): key + " reused across phases" }
def completedRuns=[]
(basedir.parentFile.listFiles()?:[]).findAll{it.directory}.each{project ->
 (new File(project,"target/testbranch-results").listFiles()?:[]).findAll{it.name.endsWith(".properties")}.each{file ->
  def p=new Properties();file.withInputStream{p.load(it)}
  if(p.startedMillis && p.closedMillis) completedRuns.add(p)
 }
}
if(completedRuns.size()>=2){
 assert completedRuns.any{a->completedRuns.any{b->a.runId!=b.runId && a.startedMillis.toLong()<b.closedMillis.toLong() && b.startedMillis.toLong()<a.closedMillis.toLong()}}: "No simultaneous independent Maven builds were observed"
 def brokerIds=[] as Set
 completedRuns.each{p->
  def manifest=new File(p.manifestDirectory,"owner.json").text
  def matcher=manifest =~ /"kafkaContainerId"\s*:\s*"([a-f0-9]{64})"/
  assert matcher.find()
  assert brokerIds.add(matcher.group(1)): "Independent Maven builds shared an owned broker container"
 }
}
return true
