package dev.omatheusmesmo.qlawkus.skill.check;

/** What {@link SkillCheck} looks for, each with the words the owner reads. */
public enum SkillRisk {

    DOWNLOAD_AND_RUN("downloads code and runs it"),
    CREDENTIAL_PATH("names a place where credentials are kept"),
    WRITE_OUTSIDE("writes outside its own folder"),
    NOT_TEXT("has a script that cannot be read as text"),
    UNUSUAL_ADDRESS("uses an address that is often used to collect data"),
    OVERRIDE_RULES("tells the agent to ignore its rules"),
    HIDE_FROM_OWNER("tells the agent to hide something from you"),
    SEND_DATA("tells the agent to send private data to an address"),
    TEXT_DIRECTION("has characters that change the order text is shown in"),
    INVISIBLE_TEXT("has characters that cannot be seen"),
    BUNDLED_NAME("has the name of a skill that comes with the agent, or almost"),
    VENDOR_CLAIM("claims to be from a vendor its source does not belong to");

    private final String description;

    SkillRisk(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
