package vn.khoa.cinema.http;

import vn.khoa.cinema.common.*;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.rmi.*;
import java.rmi.registry.LocateRegistry;
import java.util.*;

/**
 * RMI CLIENT (chạy ngầm bên trong HTTP server, không giao diện).
 * Tìm RMI server theo thứ tự: -Dcinema.rmi.host -> 127.0.0.1 -> UDP broadcast trong LAN.
 * Tự kết nối lại khi RMI server khởi động lại.
 */
final class RmiGateway {
    @FunctionalInterface
    interface RmiCall<T> {
        T run(CinemaService service) throws RemoteException, CinemaException;
    }

    private volatile CinemaService service;
    private volatile String host = "(chưa kết nối)";

    String host() {
        return host;
    }

    /** Gọi một phương thức RMI; thử lại 1 lần nếu stub cũ không còn dùng được. */
    <T> T call(RmiCall<T> call) throws RemoteException, CinemaException {
        try {
            return call.run(service());
        } catch (java.rmi.ConnectException | ConnectIOException | NoSuchObjectException e) {
            // Các lỗi này xảy ra TRƯỚC khi server thực thi -> thử lại an toàn, không bị gọi trùng.
            service = null;
            System.out.println("[RMI-CLIENT] Mất kết nối, đang kết nối lại...");
            return call.run(service());
        }
    }

    private CinemaService service() throws RemoteException {
        CinemaService current = service;
        if (current != null) return current;
        synchronized (this) {
            if (service == null) service = connect();
            return service;
        }
    }

    private CinemaService connect() throws RemoteException {
        String fixed = System.getProperty("cinema.rmi.host", "").trim();
        List<String> candidates = new ArrayList<>();
        if (!fixed.isEmpty()) candidates.add(fixed);
        else {
            candidates.add("127.0.0.1");
            candidates.addAll(discover());
        }
        for (String candidate : candidates) {
            try {
                CinemaService found = lookup(candidate);
                host = candidate;
                System.out.println("[RMI-CLIENT] Đã kết nối RMI server tại " + candidate);
                return found;
            } catch (Exception ignored) {
            }
        }
        throw new java.rmi.ConnectException("Không tìm thấy RMI server. Hãy chạy CinemaRmiServer trước.");
    }

    private static CinemaService lookup(String host) throws Exception {
        CinemaService found =
                (CinemaService)
                        LocateRegistry.getRegistry(
                                        host, Network.REGISTRY_PORT, new TimeoutSocketFactory(4000))
                                .lookup(CinemaService.NAME);
        if (!CinemaService.VERSION.equals(found.ping()))
            throw new RemoteException("Phiên bản RMI server không tương thích.");
        return found;
    }

    /** Gửi gói UDP broadcast; RMI server trả lời -> lấy được IP của nó. */
    private static List<String> discover() {
        List<String> found = new ArrayList<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            Set<InetAddress> targets = new LinkedHashSet<>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InterfaceAddress a : nic.getInterfaceAddresses())
                    if (a.getBroadcast() != null) targets.add(a.getBroadcast());
            }
            socket.setBroadcast(true);
            socket.setSoTimeout(400);
            byte[] request = Network.DISCOVER.getBytes(StandardCharsets.UTF_8);
            for (int attempt = 0; attempt < 2 && found.isEmpty(); attempt++) {
                for (InetAddress target : targets) {
                    try {
                        socket.send(
                                new DatagramPacket(
                                        request, request.length, target, Network.DISCOVERY_PORT));
                    } catch (Exception ignored) {
                    }
                }
                long deadline = System.currentTimeMillis() + 800;
                while (System.currentTimeMillis() < deadline) {
                    try {
                        DatagramPacket answer = new DatagramPacket(new byte[256], 256);
                        socket.receive(answer);
                        String text =
                                new String(
                                        answer.getData(), 0, answer.getLength(), StandardCharsets.UTF_8);
                        String ip = answer.getAddress().getHostAddress();
                        if (text.equals(Network.ANSWER + ":" + Network.REGISTRY_PORT)
                                && !found.contains(ip)) found.add(ip);
                    } catch (SocketTimeoutException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            System.out.println("[RMI-CLIENT] Discovery lỗi: " + e.getMessage());
        }
        return found;
    }
}
