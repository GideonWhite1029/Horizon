package dev.gideonwhite1029.horizon.protocol.core.invoker;

import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.IdentifierSelector;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import net.minecraft.network.FriendlyByteBuf;

import java.lang.reflect.Method;

/**
 * Invokes a {@link ProtocolHandler.BytebufReceiver} handler. Handlers may return
 * {@code boolean}/{@code Boolean} to explicitly accept or decline a packet, or
 * {@code void} to process it and mark it handled while the owning protocol is active.
 */
public class BytebufReceiverInvokerHolder extends AbstractInvokerHolder<ProtocolHandler.BytebufReceiver> {

    private final boolean voidReturn;

    public BytebufReceiverInvokerHolder(HorizonProtocol owner, Method invoker, ProtocolHandler.BytebufReceiver handler) {
        super(owner, invoker, handler, null, handler.stage().identifier(), FriendlyByteBuf.class);
        Class<?> returnType = invoker.getReturnType();
        if (returnType != void.class && returnType != boolean.class && returnType != Boolean.class) {
            throw new IllegalArgumentException("Return type mismatch in " + owner.getClass().getName() + "#" + invoker.getName()
                    + ": expected void, boolean or Boolean but found " + returnType.getName());
        }
        this.voidReturn = returnType == void.class;
    }

    public boolean invoke(IdentifierSelector selector, FriendlyByteBuf buf) {
        Object result = invoke0(false, selector.select(handler.stage()), buf);
        if (voidReturn) {
            return owner().isActive();
        }
        return result instanceof Boolean handled && handled;
    }
}
