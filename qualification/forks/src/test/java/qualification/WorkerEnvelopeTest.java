package qualification;

import org.junit.jupiter.api.Test;
import javax.crypto.AEADBadTagException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class WorkerEnvelopeTest {
    @Test void retainedPacketIsEncryptedAndUsesFreshNonces() throws Exception {
        byte[] key=WorkerEnvelope.newKey(),plain="controlled endpoint credential \u2603".getBytes(StandardCharsets.UTF_8);
        String first=WorkerEnvelope.seal(plain,"OneTest",key),second=WorkerEnvelope.seal(plain,"OneTest",key);
        assertNotEquals(first,second);assertFalse(first.contains("controlled endpoint credential"));
        assertArrayEquals(plain,WorkerEnvelope.open(first,"OneTest",key));
        assertArrayEquals(plain,WorkerEnvelope.open(second,"OneTest",key));
    }
    @Test void modifiedCiphertextWrongKeyAndWrongWorkerFailAuthentication() throws Exception {
        byte[] key=WorkerEnvelope.newKey();String packet=WorkerEnvelope.seal("controlled secret".getBytes(StandardCharsets.UTF_8),"OneTest",key);
        assertThrows(AEADBadTagException.class,()->WorkerEnvelope.open(packet,"OneTest",WorkerEnvelope.newKey()));
        assertThrows(AEADBadTagException.class,()->WorkerEnvelope.open(packet,"TwoTest",key));
        String[] fields=packet.split(":");byte[] ciphertext=Base64.getDecoder().decode(fields[2]);ciphertext[ciphertext.length-1]^=1;
        String modified=fields[0]+":"+fields[1]+":"+Base64.getEncoder().encodeToString(ciphertext);
        assertThrows(AEADBadTagException.class,()->WorkerEnvelope.open(modified,"OneTest",key));
    }
    @Test void oversizedMalformedAndUnboundPacketsAreRejected() {
        byte[] key=WorkerEnvelope.newKey();
        assertThrows(IllegalArgumentException.class,()->WorkerEnvelope.seal(new byte[32769],"OneTest",key));
        assertThrows(IllegalArgumentException.class,()->WorkerEnvelope.open("x".repeat(65537),"OneTest",key));
        assertThrows(IllegalArgumentException.class,()->WorkerEnvelope.open("v0:a:b","OneTest",key));
        assertThrows(IllegalArgumentException.class,()->WorkerEnvelope.open("v1:!:!","OneTest",key));
        assertThrows(IllegalArgumentException.class,()->WorkerEnvelope.seal(new byte[0],"unknown",key));
    }
}
