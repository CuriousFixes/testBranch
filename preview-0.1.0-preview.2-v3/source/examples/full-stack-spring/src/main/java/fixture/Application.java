package fixture;
@org.springframework.boot.autoconfigure.SpringBootApplication
@org.springframework.cache.annotation.EnableCaching
@org.springframework.boot.autoconfigure.EnableAutoConfiguration
@org.springframework.kafka.annotation.EnableKafka
@org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses=Account.class)
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses=AccountRepository.class)
public class Application {
 public static void main(String[] args) { org.springframework.boot.SpringApplication.run(Application.class,args); }
 @org.springframework.context.annotation.Bean Inbox inbox() { return new Inbox(); }
 static class Inbox {
  final java.util.concurrent.BlockingQueue<String> messages=new java.util.concurrent.LinkedBlockingQueue<>();
  @org.springframework.kafka.annotation.KafkaListener(topics="${testbranch.kafka.topics.orders:orders}") void receive(String message) { if(message.length()>0) messages.add(message); }
 }
}
