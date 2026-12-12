package vn.khoa.cinema.rmiserver;

import vn.khoa.cinema.common.*;

import java.nio.file.*;
import java.rmi.registry.*;
import java.rmi.server.UnicastRemoteObject;
import java.time.Clock;

/**
 * RMI SERVER (chạy ngầm, không giao diện).
 * - Là thành phần DUY NHẤT đọc/ghi file lưu trữ (cinema.bin).
 * - Xử lý toàn bộ nghiệp vụ: đăng ký, đăng nhập, đặt vé, hủy vé.
 * - Chỉ nhận lời gọi từ RMI client (nằm trong CinemaHttpServer).
 *
 * Tùy chọn VM: -Dcinema.host=IP_LAN  -Dcinema.data=thư_mục_dữ_liệu
 */
public final class RmiServerMain {
    public static void main(String[] args) throws Exception {
        String address = System.getProperty("cinema.host", Network.localAddress());
        System.setProperty("java.rmi.server.hostname", address);
        System.setProperty("java.rmi.server.useCodebaseOnly", "true");
        Path data =
                Path.of(
                        System.getProperty(
                                "cinema.data",
                                Path.of(System.getProperty("user.home"), ".cinema-rmi", "data-v2")
                                        .toString()));

        CinemaServiceImpl service = new CinemaServiceImpl(data, Clock.system(Models.ZONE));
        Registry registry = null;
        DiscoveryServer discovery = null;
        try {
            registry = LocateRegistry.createRegistry(Network.REGISTRY_PORT);
            CinemaService stub =
                    (CinemaService)
                            UnicastRemoteObject.exportObject(
                                    service,
                                    Network.SERVICE_PORT,
                                    new TimeoutSocketFactory(7000),
                                    null,
                                    RpcFilters.incoming());
            registry.rebind(CinemaService.NAME, stub);
            discovery = new DiscoveryServer();
        } catch (Exception e) {
            if (discovery != null) discovery.close();
            try {
                UnicastRemoteObject.unexportObject(service, true);
            } catch (Exception ignored) {
            }
            if (registry != null) UnicastRemoteObject.unexportObject(registry, true);
            service.close();
            throw e;
        }

        DiscoveryServer activeDiscovery = discovery;
        Registry activeRegistry = registry;
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(
                                () -> {
                                    activeDiscovery.close();
                                    try {
                                        UnicastRemoteObject.unexportObject(service, true);
                                        UnicastRemoteObject.unexportObject(activeRegistry, true);
                                        service.close();
                                    } catch (Exception e) {
                                        System.err.println(e.getMessage());
                                    }
                                }));

        System.out.println("==================================================");
        System.out.println("      CINEMA  •  RMI SERVER (chạy ngầm)");
        System.out.println("==================================================");
        System.out.println("Địa chỉ RMI        : " + address);
        System.out.println("Registry / Service : " + Network.REGISTRY_PORT + " / " + Network.SERVICE_PORT + " (TCP)");
        System.out.println("LAN discovery      : " + Network.DISCOVERY_PORT + " (UDP)");
        System.out.println("File lưu trữ       : " + data.toAbsolutePath().resolve("cinema.bin"));
        System.out.println("Tài khoản demo     : khoa / Khoa@123  |  linh / Linh@123  |  admin / Admin@123 (Admin)");
        System.out.println("Tiếp theo: chạy CinemaHttpServer. Ctrl+C / Stop để dừng.");
        System.out.println("--------------------------------------------------");
    }
}
