"""Execute the actual Invoker process guards with controlled handle observations; no process or Docker deletion."""
import argparse,json,subprocess,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
parser=argparse.ArgumentParser();parser.add_argument('--groovy-jar',type=Path,required=True)
args=parser.parse_args()

class GuardianProcessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not args.groovy_jar.is_file():raise RuntimeError('Missing executed Invoker Groovy runtime')
        source=(ROOT/'testbranch-maven-extension/src/it/forced-owner/verify.groovy').read_text()
        cls.owner=source[source.index('if(ownerProcess.isPresent()) {'):source.index('assert !(new File(basedir')]
        start=source.index('  if(handle.isAlive()) {');end=source.index('// API NotFound',start)
        cls.worker=source[start:end].rsplit('}',2)[0]
        cls.base=ROOT/'target/guardian-process-controls';cls.base.mkdir(parents=True,exist_ok=True)

    def check_guard(self,name,alive,start_millis,owner,passes,kills=0):
        initial='Optional.empty()' if start_millis is None else 'Optional.of(java.time.Instant.ofEpochMilli('+str(start_millis)+'L))'
        setup="def live=ALIVE\nint kills=0\ndef handle\nhandle=[isAlive:{live},info:{[startInstant:{START}]},destroyForcibly:{kills++;live=false},onExit:{java.util.concurrent.CompletableFuture.completedFuture(handle)}]\ndef owner=[ownerStartMillis:'1000']\ndef worker=[processStartMillis:'1000']\ndef ownerProcess=Optional.of(handle)\nboolean accepted=false\ntry {\n".replace('ALIVE',str(alive).lower()).replace('START',initial)
        tail="\n accepted=true\n} catch(AssertionError rejected) { }\nif(accepted!=PASS || kills!=KILLS)throw new AssertionError('Incorrect guard decision: accepted='+accepted+' kills='+kills)\n".replace('PASS',str(passes).lower()).replace('KILLS',str(kills))
        file=self.base/(name+'.groovy');file.write_text(setup+(self.owner if owner else self.worker)+tail)
        java='java'
        result=subprocess.run([java,'-Xmx128m','-cp',str(args.groovy_jar.resolve()),'groovy.ui.GroovyMain',str(file)],capture_output=True,text=True,timeout=30)
        (self.base/(name+'.log')).write_text(result.stdout+result.stderr)
        self.assertEqual(0,result.returncode,result.stdout+result.stderr)

    def test_exited_owner_with_missing_metadata_is_accepted_without_process_action(self):self.check_guard('owner-exited-missing',False,None,True,True)
    def test_live_owner_is_rejected_even_with_matching_metadata(self):self.check_guard('owner-live',True,1000,True,False)
    def test_exited_owner_with_mismatched_metadata_is_rejected(self):self.check_guard('owner-mismatch',False,2000,True,False)
    def test_exited_worker_with_missing_metadata_needs_no_termination(self):self.check_guard('worker-exited-missing',False,None,False,True)
    def test_live_worker_with_missing_metadata_is_never_terminated(self):self.check_guard('worker-missing',True,None,False,False)
    def test_live_worker_with_mismatched_identity_is_never_terminated(self):self.check_guard('worker-mismatch',True,2000,False,False)
    def test_only_matching_live_worker_is_terminated(self):self.check_guard('worker-matching',True,1000,False,True,1)

if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(GuardianProcessTests))
    summary=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==7)
    (ROOT/'target/guardian-process-contract-tests.json').write_text(json.dumps(summary,indent=2)+'\n')
    raise SystemExit(0 if summary['passed'] else 1)
