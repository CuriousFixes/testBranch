package qualification;
public abstract class ForkWork {
 @org.junit.jupiter.api.Test void isolatedSpringAndProviderWorkload() throws Exception { ForkScaleBenchmark.forkedWork(getClass().getSimpleName()); }
}
