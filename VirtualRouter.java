import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class VirtualRouter {

    record Port(String ip, int port) {}

    private final String myId;
    private final String configPath;

    private final Map<String, Port> devices = new HashMap<>();
    private final Map<String, List<String>> adj = new HashMap<>();

    private Port me;
    private DatagramSocket socket;
    private final Map<String, String> fwd = new HashMap<>();

    public VirtualRouter(String myId, String configPath) {
        this.myId = myId.trim();
        this.configPath = configPath.trim();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.out.println("Usage: java VirtualRouter <ROUTER_ID> <CONFIG_FILE>");
            return;
        }
        VirtualRouter r = new VirtualRouter(args[0], args[1]);
        r.loadConfig();
        r.initForwardingTable();
        r.run();
    }

    private void loadConfig() throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(configPath))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;

                String[] t = line.split("\\s+");
                String kind = t[0].toUpperCase(Locale.ROOT);

                if (kind.equals("DEVICE")) {
                    String id = t[1];
                    String ip = t[2];
                    int port = Integer.parseInt(t[3]);
                    devices.put(id, new Port(ip, port));
                    adj.putIfAbsent(id, new ArrayList<>());
                } else if (kind.equals("LINK")) {
                    String a = t[1], b = t[2];
                    adj.putIfAbsent(a, new ArrayList<>());
                    adj.putIfAbsent(b, new ArrayList<>());
                    adj.get(a).add(b);
                    adj.get(b).add(a);
                } else {

                }
            }
        }

        me = devices.get(myId);
        if (me == null) throw new IllegalArgumentException("Missing DEVICE for " + myId);

        socket = new DatagramSocket(me.port);
        socket.setReuseAddress(true);

        System.out.println("Router " + myId + " listening on " + me.ip + ":" + me.port);
        System.out.println("Neighbors: " + adj.getOrDefault(myId, List.of()));
        System.out.println();
    }

    private void initForwardingTable() {
        if (myId.equals("R1")) {
            fwd.put("net1", "LEFT");
            fwd.put("net2", "RIGHT");
            fwd.put("net3", "net2.R2");
        } else if (myId.equals("R2")) {
            fwd.put("net3", "RIGHT");
            fwd.put("net2", "LEFT");
            fwd.put("net1", "net2.R1");
        }
    }

    private void run() throws Exception {
        byte[] buf = new byte[4096];

        while (true) {
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            socket.receive(pkt);

            String frame = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
            String[] p = frame.split(":", 5);
            if (p.length < 5) continue;

            String srcMac = p[0].trim();
            String dstMac = p[1].trim();
            String srcVip = p[2].trim();
            String dstVip = p[3].trim();
            String msg    = p[4];
            System.out.println("[" + myId + "] RECEIVED");
            printFrame(srcMac, dstMac, srcVip, dstVip, msg);


            if (!dstMac.equals(myId)) {
                System.out.println("[" + myId + "] DEBUG: received and ignored (dstMAC=" + dstMac + ")");
                System.out.println();
                continue;
            }


            String dstSubnet = subnetOf(dstVip);
            String action = fwd.get(dstSubnet);
            if (action == null) {
                System.out.println("[" + myId + "] DROP (no route)\n");
                continue;
            }

            Port outNeighbor;
            String nextHopId;

            if (action.equals("LEFT") || action.equals("RIGHT")) {

                outNeighbor = pickNeighbor(action);
                nextHopId = idOf(dstVip);
            } else {

                nextHopId = idOf(action);
                outNeighbor = pickNeighbor(myId.equals("R1") ? "RIGHT" : "LEFT");
            }


            String newSrcMac = myId;
            String newDstMac = nextHopId;

            String outFrame = newSrcMac + ":" + newDstMac + ":" + srcVip + ":" + dstVip + ":" + msg;


            System.out.println("[" + myId + "] FORWARDED");
            printFrame(newSrcMac, newDstMac, srcVip, dstVip, msg);
            System.out.println();

            send(outFrame, outNeighbor);
        }
    }

    private void send(String frame, Port target) throws Exception {
        byte[] data = frame.getBytes(StandardCharsets.UTF_8);
        InetAddress addr = InetAddress.getByName(target.ip);
        socket.send(new DatagramPacket(data, data.length, addr, target.port));
    }

    private Port pickNeighbor(String side) {

        if (myId.equals("R1")) {
            return side.equals("LEFT") ? devices.get("S1") : devices.get("R2");
        } else {
            return side.equals("LEFT") ? devices.get("R1") : devices.get("S2");
        }
    }

    private static String subnetOf(String vip) {
        int dot = vip.indexOf('.');
        return (dot < 0) ? vip : vip.substring(0, dot);
    }

    private static String idOf(String vip) {
        int dot = vip.lastIndexOf('.');
        return (dot < 0) ? vip : vip.substring(dot + 1);
    }

    private void printFrame(String srcMac, String dstMac, String srcVip, String dstVip, String msg) {
        System.out.println("  srcMAC=" + srcMac);
        System.out.println("  dstMAC=" + dstMac);
        System.out.println("  srcIP =" + srcVip);
        System.out.println("  dstIP =" + dstVip);
        System.out.println("  msg  =" + msg);
    }
}
