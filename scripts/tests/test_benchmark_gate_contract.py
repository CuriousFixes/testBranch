"""Negative controls for benchmark gate execution; synthetic values are not product measurements."""
import csv,json,os,subprocess,sys,tempfile,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
FIELDS='measurement mode size strategy trial workers provision_ms workload_ms cleanup_ms total_ms jvm_cpu_ms max_observed_container_cpu_percent max_observed_container_memory_bytes peak_owned_containers stats_samples observer_overhead_ms status failure_phase failure_class owned_leaks'.split()
class BenchmarkGateTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.base=Path(self.tmp.name)
        self.rows=[]
        for mode in ('fresh-infrastructure','warm-infrastructure'):
            for strategy in ('SEQUENTIAL','DUPLICATED','MANUAL_SHARED','TESTBRANCH'):
                for trial in range(1,4):
                    values=['timing',mode,'SMALL',strategy,str(trial),'2','1','1','1','3','1','NA','NA','6','0','0','PASS','','','0']
                    self.rows.append(dict(zip(FIELDS,values)))
    def save(self):
        file=self.base/'input.csv'
        with file.open('w',newline='') as out:
            writer=csv.DictWriter(out,FIELDS);writer.writeheader();writer.writerows(self.rows)
        return file
    def run_scale(self,measurement='timing',trials=3):
        return subprocess.run([sys.executable,'-I','-O',str(ROOT/'scripts/verify-scale-results.py'),str(self.save()),'--trials',str(trials),'--workers','2','--size','SMALL','--measurement',measurement],capture_output=True,text=True,timeout=10)
    def resources(self):
        for row in self.rows:
            peak=3 if row['strategy']=='SEQUENTIAL' else 6 if row['strategy']=='DUPLICATED' else 4
            row.update(measurement='resources',stats_samples='1',max_observed_container_memory_bytes='1024',max_observed_container_cpu_percent='5',peak_owned_containers=str(peak))
            file=self.base/('input.csv.'+('warm' if row['mode'].startswith('warm') else 'fresh')+'.'+row['strategy']+'.'+row['trial']+'.docker.csv')
            file.write_text('memory_bytes,cpu_percent,owned_containers,host_free_bytes\n1024,5,'+str(peak)+',1000000000\n')
    def test_complete_synthetic_timing_matrix_is_accepted(self):
        result=self.run_scale();self.assertEqual(0,result.returncode,result.stderr);self.assertEqual(24,json.loads(result.stdout)['rows'])
    def test_complete_resource_matrix_requires_real_sample_files(self):
        self.resources();result=self.run_scale('resources');self.assertEqual(0,result.returncode,result.stderr)
    def test_failed_or_leaking_trials_are_rejected_under_optimization(self):
        for field,value in [('status','FAIL'),('owned_leaks','1'),('failure_class','controlled_failure')]:
            with self.subTest(field=field):
                previous=self.rows[0][field];self.rows[0][field]=value
                self.assertNotEqual(0,self.run_scale().returncode);self.rows[0][field]=previous
    def test_missing_and_duplicate_rows_are_rejected(self):
        first=self.rows.pop();self.assertNotEqual(0,self.run_scale().returncode)
        self.rows.append(self.rows[0]);self.assertNotEqual(0,self.run_scale().returncode);self.rows[-1]=first
    def test_nonfinite_negative_and_inconsistent_phases_are_rejected(self):
        for value in ('NaN','-1','100'):
            with self.subTest(value=value):
                self.rows[0]['provision_ms']=value;self.assertNotEqual(0,self.run_scale().returncode)
    def test_empty_zero_trial_matrix_cannot_be_success(self):
        self.rows=[];self.assertNotEqual(0,self.run_scale(trials=0).returncode)
    def test_missing_or_inconsistent_resource_observations_are_rejected(self):
        self.resources();sample=next(self.base.glob('*.docker.csv'));original=sample.read_bytes();sample.unlink()
        self.assertNotEqual(0,self.run_scale('resources').returncode)
        sample.write_bytes(original.replace(b'1024',b'2048'));self.assertNotEqual(0,self.run_scale('resources').returncode)
    def test_legacy_summary_retains_checks_when_optimized(self):
        timing=ROOT/'docs/benchmark-data/2026-12-03/timing.csv';resources=ROOT/'docs/benchmark-data/2026-12-03/resources.csv'
        command=[sys.executable,'-I','-O',str(ROOT/'scripts/summarize-full-stack-benchmark.py')]
        result=subprocess.run(command+[str(timing),str(resources)],capture_output=True,text=True,encoding='utf-8',env=os.environ|{'PYTHONUTF8':'1'},timeout=10)
        self.assertEqual(0,result.returncode,result.stderr)
        corrupted=self.base/'legacy.csv';corrupted.write_text(timing.read_text().replace('fresh-infrastructure','unknown-infrastructure',1))
        result=subprocess.run(command+[str(corrupted),str(resources)],capture_output=True,timeout=10)
        self.assertNotEqual(0,result.returncode)
    def test_model_binary_identity_guard_cannot_be_optimized_away(self):
        jar=self.base/'wrong.jar';jar.write_bytes(b'controlled wrong binary')
        result=subprocess.run([sys.executable,'-I','-O',str(ROOT/'scripts/check-ownership-models.py'),'--jar',str(jar),'--output',str(self.base/'models')],capture_output=True,text=True,timeout=10)
        self.assertNotEqual(0,result.returncode);self.assertIn('Unexpected TLC binary',result.stderr)
        self.assertFalse((self.base/'models/summary.json').exists())
if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(BenchmarkGateTests))
    summary=dict(tests=result.testsRun,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped),passed=result.wasSuccessful() and result.testsRun==9)
    (ROOT/'target/benchmark-gate-contract-tests.json').write_text(json.dumps(summary,indent=2)+'\n')
    raise SystemExit(0 if summary['passed'] else 1)
