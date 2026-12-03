package vn.khoa.cinema.common;

import java.io.ObjectInputFilter;

/** Giới hạn dữ liệu giải tuần tự mà RMI server chấp nhận từ client. */
public final class RpcFilters {
    private RpcFilters() {}

    public static ObjectInputFilter incoming() {
        return ObjectInputFilter.Config.createFilter(
                "maxdepth=30;maxrefs=10000;maxarray=10000;"
                        + "vn.khoa.cinema.common.**;java.base/*;java.rmi/*;!*");
    }
}
