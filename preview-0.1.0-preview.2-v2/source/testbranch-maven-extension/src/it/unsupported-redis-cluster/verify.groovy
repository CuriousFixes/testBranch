assert !new File(basedir,"target/testbranch-results").exists()
assert !new File(basedir,"target/evidence").exists()
assert new File(basedir,"build.log").text.contains("Redis Cluster/shared namespace modes are unsupported")
return true
