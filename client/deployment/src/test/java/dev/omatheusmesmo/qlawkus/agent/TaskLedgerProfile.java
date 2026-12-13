package dev.omatheusmesmo.qlawkus.agent;

import java.util.Map;

/**
 * The fixture profile with the task ledger on (#1031), told that the scripted tools of {@link LongTaskTools} read,
 * edit and build the way the real {@code readFile}, {@code editFile} and {@code runCommand} do.
 */
public class TaskLedgerProfile extends LongTurnCompactionFixtureTest.Profiles {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> config = super.getConfigOverrides();
        config.put("qlawkus.agent.ledger.enabled", "true");
        config.put("qlawkus.agent.ledger.read-tools", "readFile,taskReadFile");
        config.put("qlawkus.agent.ledger.edit-tools", "writeFile,editFile,deleteFile,taskEditFile");
        config.put("qlawkus.agent.ledger.command-tools", "runCommand,taskRunBuild");
        config.put("qlawkus.agent.ledger.verification-commands", "mvn,taskRunBuild");
        return config;
    }
}
