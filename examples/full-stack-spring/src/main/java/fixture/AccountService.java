package fixture;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reference workload: separate database/Kafka transactions and a Redis-backed read cache. */
@Service
public class AccountService {
    private final AccountRepository accounts;
    private final KafkaTemplate<String,String> kafka;
    private final String topic;
    public AccountService(AccountRepository accounts,KafkaTemplate<String,String> kafka,
                          @Value("${testbranch.kafka.topics.orders:orders}") String topic){
        this.accounts=accounts;this.kafka=kafka;this.topic=topic;
    }
    @Transactional(transactionManager="transactionManager")
    @org.springframework.cache.annotation.CacheEvict(cacheNames="accounts",key="#p0")
    public void record(int id,String value){
        accounts.saveAndFlush(new Account(id,value));
        kafka.executeInTransaction(operations->operations.send(topic,Integer.toString(id),value));
    }
    @Cacheable(cacheNames="accounts",key="#p0")
    public String value(int id){return accounts.findById(id).orElseThrow().value;}
}
