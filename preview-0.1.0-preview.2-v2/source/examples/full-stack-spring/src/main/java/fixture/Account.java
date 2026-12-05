package fixture;
@jakarta.persistence.Entity @jakarta.persistence.Table(name="account")
public class Account {
 @jakarta.persistence.Id Integer id;
 String value;
 protected Account() { }
 Account(Integer id,String value) { this.id=id; this.value=value; }
}
