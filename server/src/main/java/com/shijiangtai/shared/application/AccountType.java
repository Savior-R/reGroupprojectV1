package com.shijiangtai.shared.application;

/**
 * 账号类型 / 授权角色。
 *
 * <p>{@code ADMIN} 为学校管理员（原“管理员”，V27 拆分后保留 code 兼容既有数据与权限）；
 * {@code SYSTEM_ADMIN} 为系统管理员（平台级，仅系统接口与数据大屏，无学校归属）。
 */
public enum AccountType {
    STUDENT,
    TEACHER,
    ADMIN,
    SYSTEM_ADMIN
}
