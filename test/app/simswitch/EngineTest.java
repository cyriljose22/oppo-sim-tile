package app.simswitch;

import java.util.*;

/** Plain JVM test: a fake phone that behaves like Android's telephony services. */
public class EngineTest {
    public static class Info {
        int id, slot, card = 1, port; String name; boolean embedded, active, apps = true;
        Info(int id, String name, boolean embedded, boolean active) {
            this.id = id; this.name = name; this.embedded = embedded; this.active = active;
            slot = active ? id - 1 : -1; card = embedded ? 5 : 0;
        }
        public int getSubscriptionId() { return id; }
        public int getSimSlotIndex() { return slot; }
        public CharSequence getDisplayName() { return name; }
        public boolean isEmbedded() { return embedded; }
        public int getCardId() { return card; }
        public int getPortIndex() { return active ? port : -1; }
        public boolean areUiccApplicationsEnabled() { return apps; }
    }
    public static class Port {
        final int i; final boolean on; Port(int i, boolean on) { this.i = i; this.on = on; }
        public int getPortIndex() { return i; } public boolean isActive() { return on; }
    }
    public static class Card {
        public int getCardId() { return 5; } public boolean isEuicc() { return true; }
        public Collection<Port> getPorts() { return Arrays.asList(new Port(0, false), new Port(1, true)); }
    }
    static class Phone implements SimEngine.Services {
        final List<Info> subs = new ArrayList<>(); int data; final List<String> log = new ArrayList<>();
        final List<Runnable> later = new ArrayList<>(); int delay = 3, slept;
        boolean esimFails, physicalStuck, nullList;
        Object isub = new Isub16(this), euicc = new Euicc(this);
        public Object isub() { return isub; } public Object phone() { return new Tel(this); }
        public Object euicc() { return euicc; } public Object callback() { return "pi"; }
        public void sleep(long ms) { if (++slept % delay == 0) { for (Runnable r : later) r.run(); later.clear(); } }
        Info i(int id) { for (Info x : subs) if (x.id == id) return x; return null; }
        List<Info> active() { List<Info> o = new ArrayList<>(); for (Info x : subs) if (x.active) o.add(x); return o; }
        void set(final Info x, final boolean on) { later.add(new Runnable() { public void run() {
            x.active = on; if (!on && data == x.id && !active().isEmpty()) data = active().get(0).id; } }); }
    }
    public static class IsubBase {
        final Phone p; IsubBase(Phone p) { this.p = p; }
        public List<Info> getAvailableSubscriptionInfoList(String a, String b) { return p.subs; }
        public List<Info> getAllSubInfoList(String a, String b) { return p.subs; }
        public int getDefaultDataSubId() { return p.data; }
        public void setDefaultDataSubId(int id) { p.log.add("data " + id); p.data = id; }
        public void setUiccApplicationsEnabled(boolean on, int id) {
            p.log.add((on ? "apps on " : "apps off ") + id); p.i(id).apps = on;
            if (!p.physicalStuck && !p.i(id).embedded) p.set(p.i(id), on);
        }
    }
    public static class Isub16 extends IsubBase { Isub16(Phone p) { super(p); }
        public List<Info> getActiveSubscriptionInfoList(String a, String b, boolean all) { return p.nullList ? null : p.active(); } }
    public static class Isub14 extends IsubBase { Isub14(Phone p) { super(p); }
        public List<Info> getActiveSubscriptionInfoList(String a, String b) { return p.active(); } }
    public static class Tel { final Phone p; Tel(Phone p) { this.p = p; }
        public List<Card> getUiccCardsInfo(String a) { return Arrays.asList(new Card()); }
        public void setDataEnabledForReason(int id, int r, boolean on, String pkg) { p.log.add("data on " + id); } }
    public static class Euicc { final Phone p; Euicc(Phone p) { this.p = p; }
        public void switchToSubscriptionWithPort(int card, int id, int port, String pkg, String pi) {
            p.log.add("esim " + id + " port " + port); if (p.esimFails) return;
            if (id == -1) { for (Info x : p.subs) if (x.embedded && x.active && x.port == port) p.set(x, false); }
            else { p.i(id).port = port; p.set(p.i(id), true); } } }
    public static class EuiccOld { final Phone p; EuiccOld(Phone p) { this.p = p; }
        public void switchToSubscription(int card, int id, String pkg, String pi) {
            p.log.add("old esim " + id); if (id == -1) { for (Info x : p.subs) if (x.embedded && x.active) p.set(x, false); } else p.set(p.i(id), true); } }

    static int n;
    static void eq(Object want, Object got) { n++; if (!want.equals(got)) throw new AssertionError("want " + want + "\n got " + got); }
    static Phone phone(boolean sim, boolean esim, int data) { Phone p = new Phone(); p.subs.add(new Info(1, "Jio", false, sim));
        p.subs.add(new Info(2, "Airtel", true, esim)); if (esim) p.i(2).port = 1; p.data = data; return p; }
    static String fail(Phone p, int mode, int a, int b) throws Exception { SimEngine e = new SimEngine(p);
        try { if (mode == 0) e.only(a, b); if (mode == 1) e.disable(a); if (mode == 2) e.data(a); if (mode == 3) e.sims(); }
        catch (SimEngine.SwitchException x) { return x.getMessage(); } return "no error"; }
    static void state(Phone p, boolean sim, boolean esim, int data) { eq(sim, p.i(1).active); eq(esim, p.i(2).active); eq(data, p.data); }

    public static void main(String[] a) throws Exception {
        Phone p = phone(false, true, 2); new SimEngine(p).only(1, 2); state(p, true, false, 1);
        eq("[apps on 1, data 1, data on 1, esim -1 port 1]", p.log.toString());          // new on before old off
        p.log.clear(); new SimEngine(p).only(2, 1); state(p, false, true, 2);
        eq("[esim 2 port 1, data 2, data on 2, apps off 1]", p.log.toString());          // wired port chosen
        p = phone(true, true, 1); new SimEngine(p).data(2); state(p, true, true, 2);
        p = phone(true, true, 1); p.isub = new Isub14(p); new SimEngine(p).only(2, 1); state(p, false, true, 2);
        p = phone(true, false, 1); p.euicc = new EuiccOld(p); new SimEngine(p).only(2, 1); state(p, false, true, 2);
        p = phone(true, false, 1); p.esimFails = true;                                   // failure keeps old SIM up
        eq("Airtel did not come on. The other SIM was not touched.", fail(p, 0, 2, 1)); state(p, true, false, 1);
        p = phone(true, false, 1); eq("Jio is the only SIM that is on.", fail(p, 1, 1, 0)); state(p, true, false, 1);
        p = phone(true, true, 1); p.physicalStuck = true;
        eq("This phone refused to turn off Jio.", fail(p, 1, 1, 0)); eq(true, p.i(1).apps); // rolled back
        p = phone(true, false, 1); eq("Turn on Airtel first.", fail(p, 2, 2, 0)); eq("[]", p.log.toString());
        p = phone(true, true, 1); p.nullList = true; eq("The phone service is still starting. Try again.", fail(p, 3, 0, 0));
        p = phone(true, true, 1); eq("Pick two different SIMs in the app.", fail(p, 0, 1, 1));
        p = phone(true, true, 1); eq("That SIM is no longer in the phone. Open the app and pick it again.", fail(p, 2, 9, 0));
        System.out.println(n + " checks passed");
    }
}
