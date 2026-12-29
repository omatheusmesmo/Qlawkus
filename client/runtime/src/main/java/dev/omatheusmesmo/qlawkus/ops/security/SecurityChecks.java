package dev.omatheusmesmo.qlawkus.ops.security;

import java.util.List;

/** Implemented by each module for the settings it owns, so a module that is not in the build is not checked. */
public interface SecurityChecks {

    List<SecurityCheck> checks();
}
