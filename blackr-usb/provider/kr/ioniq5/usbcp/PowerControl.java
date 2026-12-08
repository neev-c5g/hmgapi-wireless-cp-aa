package kr.ioniq5.usbcp;

import java.io.File;

/** Apply the durable power decision and fence any in-flight AP observation. */
public final class PowerControl {
    private final PowerLatch latch;
    private final ApState ap;
    private final PowerReaderEvidence reader;
    public PowerControl(PowerLatch latch,ApState ap,long now){
        this(latch,ap,now,new PowerReaderEvidence(new File("/data/local/tmp/neev_usb_wifi"),new File("/proc")));
    }
    PowerControl(PowerLatch latch,ApState ap,long now,PowerReaderEvidence reader){
        this.latch=latch;this.ap=ap;this.reader=reader;ap.demand(!latch.paused(),now);
    }
    public synchronized int accept(PowerLatch.Event event,long nanos,long millis){
        int result=latch.accept(event,nanos);ap.demand(!latch.paused(),millis);return result;
    }
    /** Reconcile the OEM reader with the same durable latch used by app hooks.
     * The AP service already follows both inputs. Provider must do so too: a
     * missing DiPO/Welcome callback must not leave its AP observations fenced
     * after an actual same-boot ignition ON. A phone's CarPlay preference is
     * deliberately not a power input and is applied separately by its caller.
     */
    public synchronized int refreshFromReader(long nanos,long millis){
        PowerLatch.Event event=reader.read(nanos);
        return event==null?PowerLatch.REJECTED:accept(event,nanos,millis);
    }
    public String state(){return latch.state();}
}
