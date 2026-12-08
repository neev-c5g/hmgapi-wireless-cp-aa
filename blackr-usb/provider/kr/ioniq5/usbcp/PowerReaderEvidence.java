// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

import java.io.File;

/** Bounded, read-only input from our root OEM power reader. Never guesses ON. */
final class PowerReaderEvidence {
    private final File base,proc;
    private final ManualPowerGate.Reader identity;
    PowerReaderEvidence(File base,File proc){
        this.base=base;this.proc=proc;identity=new ManualPowerGate.Reader(base,proc);
    }
    PowerLatch.Event read(long now){
        if(now<=0)return null;
        try {
            String boot=ManualPowerGate.read(new File(proc,"sys/kernel/random/boot_id"),128).trim();
            String value=ManualPowerGate.read(new File(base,"door-power-state"),512);
            // Verify the reader only when an ON record would need authority.
            // OFF checkpoints remain durable if the reader exited at shutdown.
            boolean on=value.indexOf(" ON ")>=0;
            return parse(value,boot,now,!on||identity.alive(now));
        }catch(Exception unavailable){return null;}
    }
    static PowerLatch.Event parse(String value,String boot,long now,boolean live){
        try {
            if(!PowerLatch.validBoot(boot)||now<=0||value==null||value.length()>512)return null;
            if(value.endsWith("\n"))value=value.substring(0,value.length()-1);
            String[] p=value.split(" ",-1);
            if(p.length!=6||value.indexOf('\n')>=0||value.indexOf('\r')>=0||!boot.equals(p[3])||
                    !p[0].matches("0|[1-9][0-9]{0,8}")||!p[4].matches("[1-9][0-9]{0,17}")||
                    !p[2].matches("unknown|0|[1-9][0-9]{0,8}")||!p[5].matches("[A-Z_]{1,64}"))return null;
            long heartbeat=Long.parseLong(p[0]),decision=Long.parseLong(p[4]),seconds=now/1000000000L;
            if(heartbeat>seconds||decision>now)return null;
            boolean off="OFF".equals(p[1]);
            if (off && !"IGN_OFF_DRIVER_DOOR".equals(p[5])) return null;
            if (!off && !("IGN_ON".equals(p[5]) || "IGN_OFF_WAIT_DOOR".equals(p[5]))) return null;
            if(!off&&(!"ON".equals(p[1])||!live||seconds-heartbeat>6))return null;
            // decision=0 is an initial baseline, never evidence of OFF->ON.
            return new PowerLatch.Event(boot,decision,off);
        }catch(RuntimeException invalid){return null;}
    }
}
