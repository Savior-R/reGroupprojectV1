package com.shijiangtai.m10search.domain;

/**
 * Effective search scopes for the current account (18 §4).
 *
 * <p>Multi-role accounts can be both student and teacher; the scopes are kept
 * separately so the permission policy can union the filters instead of
 * silently dropping one role.
 */
public record SearchScope(boolean student, boolean teacher) {

    public boolean canSearch() {
        return student || teacher;
    }
}
