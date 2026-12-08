// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Numeric native-Navi output evidence only. Never alters or invokes a writer.
 * Per-writer deduplication and a one-second rate limit bound logging work; the
 * existing rotating recorder owns disk retention. No road names or GPS fields. */
public final class NativeGuidanceTrace {
    public interface Sink { void event(String line); }
    /** Must be a nonblocking in-process check, such as ModContext.enabled(). */
    public interface Gate { boolean enabled(); }
    private static final String[] WRITERS = { "update_tbt_info", "update_tbt_sub_info",
        "update_tbt_sub_info_b", "update_tbt_sub_info_2c", "update_remain_dis" };
    // F = boxed float, I = boxed int. Exact NavigationCluster signatures.
    private static final String[] TYPES = { "IIFFIIIII", "FIIIIIIFI", "FIIIIIIFII", "IIIIIIIII", "IIII" };
    private final Sink sink;
    private final Gate gate;
    private final String[] sent = new String[WRITERS.length];
    private final long[] at = new long[WRITERS.length];
    private final AtomicReference<TimeGate> suppressedAt = new AtomicReference<TimeGate>();
    // High/low unsigned words hold saturating int32 call/drop counters in one
    // atomic snapshot so concurrent callbacks cannot report inconsistent pairs.
    private final AtomicLong suppressedCounts = new AtomicLong();
    private final AtomicReference<Sample> pending = new AtomicReference<Sample>();
    // Even=enabled, odd=disabled. Every transition invalidates old samples.
    private final AtomicLong lifecycle = new AtomicLong(), pendingYield = new AtomicLong(-1);
    private final AtomicBoolean stopped = new AtomicBoolean(), phoneOwned = new AtomicBoolean();
    private final Thread worker;

    private static final class Sample {
        final int a,b,c,d,calls,dropped; final long elapsed,generation;
        Sample(int a,int b,int c,int d,int calls,int dropped,long elapsed,long generation) {
            this.a=a;this.b=b;this.c=c;this.d=d;this.calls=calls;this.dropped=dropped;this.elapsed=elapsed;this.generation=generation;
        }
    }
    private static final class TimeGate {
        final long generation, at;
        TimeGate(long generation,long at) { this.generation=generation;this.at=at; }
    }
    public NativeGuidanceTrace(Sink sink) { this(sink, new Gate(){public boolean enabled(){return true;}}); }
    public NativeGuidanceTrace(Sink sink, Gate gate) {
        this.sink = sink;this.gate=gate;
        Thread created = null;
        if (sink != null) try {
            created = new Thread(new Runnable(){public void run(){ drain(); }}, "native-lane-trace");
            created.setDaemon(true);created.start();
        } catch(Throwable unavailable) { created = null; }
        worker=created;
    }
    private void count(boolean dropped) {
        for (;;) {
            long old=suppressedCounts.get();
            int value=dropped ? (int)old : (int)(old>>>32);
            if(value==Integer.MAX_VALUE)return;
            long next=old+(dropped ? 1L : (1L<<32));
            if(suppressedCounts.compareAndSet(old,next))return;
        }
    }
    private void wake() { if(worker!=null)LockSupport.unpark(worker); }
    private boolean allowed(long generation) {
        if(stopped.get() || generation<0 || (generation&1)!=0 || lifecycle.get()!=generation || gate==null)return false;
        try { return gate.enabled() && lifecycle.get()==generation && !stopped.get(); }
        catch(Throwable ignored) { return false; }
    }
    private void drain() {
        while(!stopped.get()) {
            long yieldGeneration=pendingYield.getAndSet(-1);
            Sample sample=pending.getAndSet(null);
            if(yieldGeneration<0 && sample==null) { LockSupport.park(); continue; }
            if(yieldGeneration>=0 && allowed(yieldGeneration)) try { sink.event("USB_CP_TBT_NATIVE_DISTANCE_YIELDED"); } catch(Throwable ignored) {}
            if(sample!=null && allowed(sample.generation)) try {
                sink.event("USB_CP_NATIVE_CP_LANE_DISTANCE values="+sample.a+","+sample.b+","+sample.c+","+sample.d
                        +" calls="+sample.calls+" dropped="+sample.dropped+" elapsed_ms="+sample.elapsed);
            } catch(Throwable ignored) { count(true); }
            else if(sample!=null) count(true);
        }
    }
    /** Nonblocking ownership notification; next native observation refreshes its baseline. */
    public void phoneOwnership() { phoneOwned.set(true); }
    /** Live disable invalidates queued diagnostics; live re-enable reuses this
     * worker. A sink call already in progress cannot be forcibly withdrawn. */
    public void setDiagnosticEnabled(boolean enabled) {
        for (;;) {
            long old=lifecycle.get();boolean wasEnabled=(old&1)==0;
            if(wasEnabled==enabled || old==Long.MAX_VALUE)return;
            if(lifecycle.compareAndSet(old,old+1)) {
                if(!enabled) {
                    Sample queued=pending.get();
                    if(queued!=null && queued.generation<=old && pending.compareAndSet(queued,null)) count(true);
                    pendingYield.compareAndSet(old,-1);
                }
                wake();return;
            }
        }
    }
    /** The one-time yield marker is also logged off the hook thread. */
    public void signalNativeDistanceYielded() {
        if(stopped.get() || worker==null)return;
        long generation=lifecycle.get();if((generation&1)!=0)return;
        pendingYield.set(generation);
        if(lifecycle.get()!=generation)pendingYield.compareAndSet(generation,-1);
        wake();
    }
    /** Stop pending diagnostics. An already-blocked sink cannot be forcibly stopped. */
    public void stopSuppressedObserver() {
        stopped.set(true);if(pending.getAndSet(null)!=null)count(true);pendingYield.set(-1);wake();
        if(worker!=null)worker.interrupt();
    }

    /** Observe a CP-suppressed native lane-distance writer without blocking.
     * Numeric evidence only: this is not a matching or write path. elapsed_ms
     * is boot-scoped and must not be correlated across separate boots. */
    public void observeSuppressedLaneDistance(Object[] args, long now, boolean carPlay) {
        if (!carPlay || stopped.get() || sink == null || now < 0 || args == null || args.length != 4) return;
        for (Object value : args) if (value == null || value.getClass() != Integer.class) return;
        long generation=lifecycle.get();if((generation&1)!=0)return;
        count(false);
        for (;;) {
            TimeGate previous=suppressedAt.get();
            if(previous!=null && previous.generation==generation && (now<previous.at || now-previous.at<1000)) { count(true);return; }
            if(suppressedAt.compareAndSet(previous,new TimeGate(generation,now)))break;
        }
        long counts=suppressedCounts.get();int calls=(int)(counts>>>32), dropped=(int)counts;
        Sample sample=new Sample((Integer)args[0],(Integer)args[1],(Integer)args[2],(Integer)args[3],calls,dropped,now,generation);
        if(worker==null || !pending.compareAndSet(null,sample)) {count(true);return;}
        if(stopped.get() || lifecycle.get()!=generation) {if(pending.compareAndSet(sample,null))count(true);return;}
        wake();
    }

    /** nativeOwner is true only for enabled native Navi when neither phone guides.
     * A suppressed phone-owned callback cannot be labeled native evidence. */
    public synchronized void observe(String writer, Object[] args, long now, boolean nativeOwner) {
        if(nativeOwner && phoneOwned.getAndSet(false)) {
            java.util.Arrays.fill(sent,null);java.util.Arrays.fill(at,0);
        }
        int slot = -1;
        for (int i = 0; i < WRITERS.length; i++) if (WRITERS[i].equals(writer)) { slot = i; break; }
        if (slot < 0) return;
        if (!nativeOwner) { sent[slot] = null; at[slot] = 0; return; }
        if (sink == null || now < 0 || args == null || args.length != TYPES[slot].length()) return;
        if (sent[slot] != null && now >= at[slot] && now - at[slot] < 1000) return;
        StringBuilder values = new StringBuilder(128);
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            if (value == null) return;
            if (i != 0) values.append(',');
            if (TYPES[slot].charAt(i) == 'I') {
                if (value.getClass() != Integer.class) return;
                values.append(((Integer) value).intValue());
            } else {
                if (value.getClass() != Float.class) return;
                float f = ((Float) value).floatValue();
                if (Float.isNaN(f) || Float.isInfinite(f)) return;
                values.append(f == 0f ? 0f : f);
            }
        }
        String key = values.toString();
        if (key.equals(sent[slot])) return;
        try { sink.event("USB_CP_NATIVE_TBT writer=" + WRITERS[slot] + " values=" + key); }
        catch (Throwable ignored) { return; } // Diagnostics cannot break vehicle guidance.
        sent[slot] = key;
        at[slot] = now;
    }
}
