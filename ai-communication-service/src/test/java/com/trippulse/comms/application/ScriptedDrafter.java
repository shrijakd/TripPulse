package com.trippulse.comms.application;

import com.trippulse.comms.application.port.out.MessageDrafter;
import com.trippulse.comms.domain.FactSheet;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** A drafter whose behaviour each test sets: answer, fail, hang. Counts calls. */
public class ScriptedDrafter implements MessageDrafter {

    public final AtomicInteger calls = new AtomicInteger();
    private volatile Function<FactSheet, Drafted> behaviour;
    private final boolean enabled;

    public ScriptedDrafter(Function<FactSheet, Drafted> behaviour) {
        this(behaviour, true);
    }

    private ScriptedDrafter(Function<FactSheet, Drafted> behaviour, boolean enabled) {
        this.behaviour = behaviour;
        this.enabled = enabled;
    }

    public static ScriptedDrafter disabled() {
        return new ScriptedDrafter(s -> {
            throw new AssertionError("a disabled drafter must not be called");
        }, false);
    }

    public void answer(Function<FactSheet, Drafted> behaviour) {
        this.behaviour = behaviour;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public String describe() {
        return enabled ? "scripted/test-model" : "none";
    }

    @Override
    public Drafted draft(FactSheet sheet) {
        calls.incrementAndGet();
        return behaviour.apply(sheet);
    }
}
