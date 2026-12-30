package app.simswitch;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The switching logic. Runs in the shell-privileged process.
 *
 * System calls are looked up by name, never by transaction number, because the numbers move between
 * Android versions. Everything is reflective, so the same code runs against fakes in test/.
 */
final class SimEngine {
    static final String SHELL = "com.android.shell";
    static final int WAIT_SECONDS = 60;
    private static final int NO_SUB = -1;
    private static final int REASON_USER = 0;
    private static final int CLASS_PROVISIONING = 1;

    interface Services {
        Object isub() throws Exception;
        Object phone() throws Exception;
        Object euicc() throws Exception;
        Object callback() throws Exception;
        void sleep(long ms) throws InterruptedException;
    }

    static final class SwitchException extends Exception {
        SwitchException(String message) { super(message); }
    }

    static final class Sim {
        int id;
        String name;
        boolean embedded;
        int slot;
        int cardId;
        int port;
        boolean active;
        boolean appsEnabled;
    }

    private final Services services;

    SimEngine(Services services) { this.services = services; }

    // ---- reading ----

    /** Installed SIMs and downloaded eSIMs, whether they are on or off. */
    List<Sim> sims() throws Exception {
        Object isub = services.isub();
        Map<Integer, Sim> out = new LinkedHashMap<>();
        for (Object info : list(isub, "getActiveSubscriptionInfoList", true)) add(out, info, true);
        for (Object info : list(isub, "getAvailableSubscriptionInfoList", false)) add(out, info, false);
        // Some vendors leave switched-off eSIM profiles out of the "available" list.
        for (Object info : list(isub, "getAllSubInfoList", false)) {
            if (Boolean.TRUE.equals(get(info, "isEmbedded"))) add(out, info, false);
        }
        return new ArrayList<>(out.values());
    }

    int dataSub() throws Exception {
        return (Integer) call(services.isub(), "getDefaultDataSubId", new Object[] {});
    }

    private static void add(Map<Integer, Sim> out, Object info, boolean active) {
        Sim s = new Sim();
        s.id = intOf(info, "getSubscriptionId", NO_SUB);
        if (s.id < 0 || out.containsKey(s.id)) return;
        if (intOf(info, "getProfileClass", NO_SUB) == CLASS_PROVISIONING) return;
        if (Boolean.TRUE.equals(get(info, "isOnlyNonTerrestrialNetwork"))) return;
        Object name = get(info, "getDisplayName");
        if (name == null || name.toString().trim().isEmpty()) name = get(info, "getCarrierName");
        s.embedded = Boolean.TRUE.equals(get(info, "isEmbedded"));
        s.name = name == null || name.toString().trim().isEmpty()
                ? (s.embedded ? "eSIM" : "SIM") : name.toString().trim();
        s.slot = intOf(info, "getSimSlotIndex", NO_SUB);
        s.cardId = intOf(info, "getCardId", NO_SUB);
        s.port = Math.max(0, intOf(info, "getPortIndex", 0));
        s.appsEnabled = !Boolean.FALSE.equals(get(info, "areUiccApplicationsEnabled"));
        s.active = active;
        out.put(s.id, s);
    }

    private Sim find(int id) throws Exception {
        for (Sim s : sims()) if (s.id == id) return s;
        throw new SwitchException("That SIM is no longer in the phone. Open the app and pick it again.");
    }

    private int activeCount() throws Exception {
        int n = 0;
        for (Sim s : sims()) if (s.active) n++;
        return n;
    }

    private boolean isActive(int id) throws Exception {
        for (Sim s : sims()) if (s.id == id) return s.active;
        return false;
    }

    // ---- switching ----

    void enable(int id) throws Exception {
        Sim s = find(id);
        if (s.active) return;
        if (!s.embedded || !s.appsEnabled) setApps(true, id);
        if (s.embedded) switchProfile(s, true);
        if (!waitFor(id, true)) throw new SwitchException(s.name + " did not come on.");
    }

    void disable(int id) throws Exception {
        Sim s = find(id);
        if (!s.active) return;
        if (activeCount() < 2) throw new SwitchException(s.name + " is the only SIM that is on.");
        if (s.embedded) {
            switchProfile(s, false);
            if (!waitFor(id, false)) throw new SwitchException(s.name + " did not turn off.");
            return;
        }
        setApps(false, id);
        if (!waitFor(id, false)) {
            setApps(true, id); // Do not leave a half-applied "off" that a reboot would pick up.
            throw new SwitchException("This phone refused to turn off " + s.name + ".");
        }
    }

    /** Same two steps as the data SIM picker in Android's own Settings. */
    void data(int id) throws Exception {
        Sim s = find(id);
        if (!s.active) throw new SwitchException("Turn on " + s.name + " first.");
        call(services.isub(), "setDefaultDataSubId", new Object[] {id});
        enableData(id);
        for (int i = 0; i < 10; i++) {
            if (dataSub() == id) return;
            services.sleep(500);
        }
        throw new SwitchException("Mobile data did not move to " + s.name + ".");
    }

    /** Preset: on comes up first and takes data. Only then does off go down. */
    void only(int on, int off) throws Exception {
        if (on == off) throw new SwitchException("Pick two different SIMs in the app.");
        try {
            enable(on);
        } catch (SwitchException e) {
            throw new SwitchException(e.getMessage() + " The other SIM was not touched.");
        }
        data(on);
        disable(off);
        // Android can pick a data SIM by itself when a SIM drops out.
        if (dataSub() != on) data(on);
    }

    private void setApps(boolean on, int id) throws Exception {
        call(services.isub(), "setUiccApplicationsEnabled", new Object[] {on, id});
    }

    private void enableData(int id) throws Exception {
        Object phone = services.phone();
        if (has(phone, "setDataEnabledForReason")) {
            call(phone, "setDataEnabledForReason",
                    new Object[] {id, REASON_USER, true, SHELL}, new Object[] {id, REASON_USER, true});
        } else if (has(phone, "setUserDataEnabled")) {
            call(phone, "setUserDataEnabled", new Object[] {id, true});
        } else {
            call(phone, "setDataEnabled", new Object[] {id, true});
        }
    }

    private boolean waitFor(int id, boolean active) throws Exception {
        for (int i = 0; i < WAIT_SECONDS; i++) {
            if (isActive(id) == active) return true;
            services.sleep(1000);
        }
        return isActive(id) == active;
    }

    // ---- eSIM ----

    private void switchProfile(Sim s, boolean on) throws Exception {
        Object card = euiccCard(s.cardId);
        int cardId = card == null ? s.cardId : intOf(card, "getCardId", s.cardId);
        int target = on ? s.id : NO_SUB;
        Object euicc = services.euicc();
        if (has(euicc, "switchToSubscriptionWithPort")) {
            int port = on ? freePort(card, cardId) : s.port;
            call(euicc, "switchToSubscriptionWithPort",
                    new Object[] {cardId, target, port, SHELL, services.callback()});
        } else {
            call(euicc, "switchToSubscription", new Object[] {cardId, target, SHELL, services.callback()});
        }
    }

    private Object euiccCard(int preferred) throws Exception {
        Object phone = services.phone();
        if (!has(phone, "getUiccCardsInfo")) return null;
        Object cards = call(phone, "getUiccCardsInfo", new Object[] {SHELL});
        Object first = null;
        if (cards instanceof List) for (Object card : (List<?>) cards) {
            if (!Boolean.TRUE.equals(get(card, "isEuicc"))) continue;
            if (intOf(card, "getCardId", NO_SUB) == preferred) return card;
            if (first == null) first = card;
        }
        return first;
    }

    /** A port with no running profile, preferring one already wired to the modem. Port 0 if all are taken. */
    private int freePort(Object card, int cardId) throws Exception {
        Object ports = card == null ? null : get(card, "getPorts");
        if (!(ports instanceof Iterable)) return 0;
        List<Integer> used = new ArrayList<>();
        for (Sim s : sims()) if (s.embedded && s.active && s.cardId == cardId) used.add(s.port);
        int spare = NO_SUB;
        for (Object port : (Iterable<?>) ports) {
            int index = intOf(port, "getPortIndex", 0);
            if (used.contains(index)) continue;
            if (Boolean.TRUE.equals(get(port, "isActive"))) return index;
            if (spare < 0) spare = index;
        }
        return Math.max(spare, 0);
    }

    // ---- reflection ----

    private static List<?> list(Object isub, String method, boolean required) throws Exception {
        Object value;
        try {
            value = call(isub, method, new Object[] {SHELL, null, true}, new Object[] {SHELL, null},
                    new Object[] {SHELL});
        } catch (Exception e) {
            if (required) throw e;
            return new ArrayList<>();
        }
        if (value instanceof List) return (List<?>) value;
        // Null means telephony is restarting. Reading that as "nothing is on" would be wrong.
        if (required) throw new SwitchException("The phone service is still starting. Try again.");
        return new ArrayList<>();
    }

    static Object get(Object target, String name) {
        try {
            return call(target, name, new Object[] {});
        } catch (Exception e) {
            return null;
        }
    }

    private static int intOf(Object target, String name, int fallback) {
        Object v = get(target, name);
        return v instanceof Integer ? (Integer) v : fallback;
    }

    private static boolean has(Object target, String name) {
        for (Method m : target.getClass().getMethods()) if (m.getName().equals(name)) return true;
        return false;
    }

    /** Calls the overload that fits the first matching argument list. */
    static Object call(Object target, String name, Object[]... candidates) throws Exception {
        Method[] methods = target.getClass().getMethods();
        for (Object[] args : candidates) {
            for (Method m : methods) {
                if (!m.getName().equals(name) || !fits(m.getParameterTypes(), args)) continue;
                try {
                    m.setAccessible(true);
                    return m.invoke(target, args);
                } catch (InvocationTargetException e) {
                    if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
                    throw e;
                }
            }
        }
        throw new SwitchException("This Android version has no " + name + ".");
    }

    private static boolean fits(Class<?>[] types, Object[] args) {
        if (types.length != args.length) return false;
        for (int i = 0; i < types.length; i++) {
            Object a = args[i];
            if (types[i] == int.class ? !(a instanceof Integer)
                    : types[i] == boolean.class ? !(a instanceof Boolean)
                    : types[i].isPrimitive() || (a != null && !types[i].isInstance(a))) return false;
        }
        return true;
    }
}
