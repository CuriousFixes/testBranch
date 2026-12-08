package qualification;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/** Benchmark transport only. Keys are inherited by live workers, never written into the retained files. */
final class WorkerEnvelope {
    private static final SecureRandom RANDOM = new SecureRandom();
    static byte[] newKey() { byte[] key=new byte[32]; RANDOM.nextBytes(key); return key; }
    static String seal(byte[] plaintext, String worker, byte[] key) throws GeneralSecurityException {
        if(plaintext.length>32768)throw new IllegalArgumentException("Worker envelope payload exceeds limit");
        byte[] nonce=new byte[12];RANDOM.nextBytes(nonce);
        var cipher=cipher(Cipher.ENCRYPT_MODE,worker,key,nonce);
        var base64=Base64.getEncoder();
        return "v1:"+base64.encodeToString(nonce)+":"+base64.encodeToString(cipher.doFinal(plaintext));
    }
    static byte[] open(String envelope, String worker, byte[] key) throws GeneralSecurityException {
        if(envelope.length()>65536)throw new IllegalArgumentException("Worker envelope exceeds limit");
        String[] fields=envelope.split(":",-1);
        if(fields.length!=3 || !fields[0].equals("v1"))throw new IllegalArgumentException("Unknown worker envelope format");
        var base64=Base64.getDecoder();byte[] nonce=base64.decode(fields[1]),ciphertext=base64.decode(fields[2]);
        // doFinal authenticates the entire bounded packet before any plaintext is returned to a worker.
        if(ciphertext.length<16 || ciphertext.length>32784)throw new IllegalArgumentException("Invalid worker ciphertext length");
        return cipher(Cipher.DECRYPT_MODE,worker,key,nonce).doFinal(ciphertext);
    }
    private static Cipher cipher(int mode,String worker,byte[] key,byte[] nonce) throws GeneralSecurityException {
        if(key.length!=32 || nonce.length!=12 || !worker.matches("[A-Za-z]{1,16}Test"))throw new IllegalArgumentException("Invalid envelope key, nonce or worker binding");
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
        cipher.updateAAD(worker.getBytes(StandardCharsets.UTF_8));return cipher;
    }
    private WorkerEnvelope() { }
}
