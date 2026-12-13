package dev.omatheusmesmo.qlawkus.agent;

import java.util.Map;

/**
 * The fixture profile with both the task ledger and periodic checkpoints enabled (#1031, #1032).
 */
public class CheckpointWithLedgerProfile extends LongTurnCompactionFixtureTest.Profiles {

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> config = super.getConfigOverrides();
        config.put("qlawkus.agent.ledger.enabled", "true");
        config.put("qlawkus.agent.checkpoint.every-rounds", "25");
        config.put("qlawkus.agent.ledger.read-tools", "readFile,taskReadFile");
        config.put("qlawkus.agent.ledger.edit-tools", "writeFile,editFile,deleteFile,taskEditFile");
        config.put("qlawkus.agent.ledger.command-tools", "runCommand,taskRunBuild");
        config.put("qlawkus.agent.ledger.verification-commands", "mvn,taskRunBuild");
        return config;
    }
}
