package app.dual.dual_license_server.business;

/**
 * A member's role in one workspace. MANAGER adds, renames and removes the workspace's linked
 * accounts and its members, and uses them; MEMBER only uses them in Dual App. Owners and Admins
 * need no workspace role: they manage every workspace through their Business role.
 */
public enum WorkspaceRole {

	MANAGER, MEMBER

}
