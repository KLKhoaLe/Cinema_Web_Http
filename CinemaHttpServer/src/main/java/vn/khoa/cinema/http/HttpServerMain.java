package vn.khoa.cinema.http;

import com.sun.net.httpserver.HttpServer;

import vn.khoa.cinema.common.Network;

import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

/**
 * HTTP SERVER (chạy ngầm, không giao diện) + RMI CLIENT (chạy ngầm, bên trong).
 *
 *  Trình duyệt (HTTP client) --HTTP--> HttpServerMain --RMI--> RmiServerMain --> file
 *
 * HTTP server KHÔNG tương tác với file lưu trữ: mọi dữ liệu đều lấy qua RMI.
 * Tùy chọn VM: -Dcinema.http.port=8080  -Dcinema.rmi.host=IP_RMI_SERVER
 */
public final class HttpServerMain {
    public static void main(String[] args) throws Exception {
        int port = Integer.getInteger("cinema.http.port", 8080);
        RmiGateway rmi = new RmiGateway();

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 64);
        server.createContext("/api/", new ApiHandler(rmi));
        server.createContext("/", new StaticHandler());
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor()); // mỗi request 1 luồng
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));

        String lan = Network.localAddress();
        System.out.println("==================================================");
        System.out.println("   CINEMA  •  HTTP SERVER + RMI CLIENT (chạy ngầm)");
        System.out.println("==================================================");
        System.out.println("Máy khác mở trình duyệt : http://" + lan + ":" + port);
        System.out.println("Trên máy này            : http://localhost:" + port);
        try {
            rmi.call(s -> s.ping());
            System.out.println("RMI server              : " + rmi.host() + ":" + Network.REGISTRY_PORT + " (OK)");
        } catch (Exception e) {
            System.out.println("RMI server              : CHƯA KẾT NỐI - " + e.getMessage());
            System.out.println("(Sẽ tự kết nối lại khi có request tiếp theo.)");
        }
        System.out.println("--------------------------------------------------");
    }
}
