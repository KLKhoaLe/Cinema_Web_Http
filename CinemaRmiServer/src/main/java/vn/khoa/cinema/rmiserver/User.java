package vn.khoa.cinema.rmiserver;

import java.io.Serializable;

/** Tài khoản lưu trong file (chỉ RMI server thấy). Mật khẩu đã được băm. */
record User(String username, String displayName, String passwordHash, boolean admin)
        implements Serializable {}
