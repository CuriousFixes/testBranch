assert !new File(basedir,"target/testbranch-results").exists()
assert !new File(basedir,"target/evidence").exists()
assert new File(basedir,"build.log").text.contains("Kafka authentication/ACL isolation is unsupported")
return true
