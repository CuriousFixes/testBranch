package io.curiousfixes.testbranch.redis;

import io.lettuce.core.resource.NettyCustomizer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import java.time.Instant;
import java.util.*;

/** Observe, without consuming, only the first inbound byte on each handshake channel. */
final class HandshakeCapture implements NettyCustomizer {
    private final Map<String, String> latest = new LinkedHashMap<>();
    private final Map<String, String> initial = new LinkedHashMap<>();
    @Override public void afterChannelInitialized(Channel channel) {
        channel.pipeline().addFirst("testbranch-handshake-evidence", new ChannelInboundHandlerAdapter() {
            private boolean first = true;
            @Override public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
                if (first && message instanceof ByteBuf bytes && bytes.isReadable()) {
                    first = false;
                    synchronized (latest) {
                        latest.put("observedAt", Instant.now().toString());
                        latest.put("channelId", context.channel().id().asLongText());
                        latest.put("localSocket", String.valueOf(context.channel().localAddress()));
                        latest.put("remoteSocket", String.valueOf(context.channel().remoteAddress()));
                        latest.put("firstInboundByte", Integer.toString(bytes.getUnsignedByte(bytes.readerIndex())));
                        byte[] prefix = new byte[Math.min(16, bytes.readableBytes())];
                        bytes.getBytes(bytes.readerIndex(), prefix);
                        latest.put("firstInboundHex", HexFormat.of().formatHex(prefix));
                        if (initial.isEmpty()) latest.forEach((key, value) -> initial.put("initial." + key, value));
                    }
                }
                context.fireChannelRead(message);
            }
        });
    }
    Map<String, String> snapshot() {
        synchronized (latest) { var result = new LinkedHashMap<>(initial); result.putAll(latest); return Map.copyOf(result); }
    }
}
