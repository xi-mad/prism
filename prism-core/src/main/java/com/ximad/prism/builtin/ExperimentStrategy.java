package com.ximad.prism.builtin;

import com.ximad.prism.config.ScenarioConfig.ExperimentDef;
import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.ExpConfig;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.plugin.IExperimentStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 0-999 bucket hash experiment shunting strategy. */
public class ExperimentStrategy implements IExperimentStrategy {
    private static final Logger log = LoggerFactory.getLogger(ExperimentStrategy.class);
    private static final int TOTAL_BUCKETS = 1000;

    @Override
    public void shunt(RecContext ctx, StepConfig config) {
        String userId = ctx.getRequest().userId();
        if (userId == null) userId = "guest";

        List<ExperimentDef> experiments = ctx.getExperiments();
        if (experiments == null || experiments.isEmpty()) {
            log.debug("No experiments defined in config, skipping shunting");
            ctx.setExpConfig(new ExpConfig());
            return;
        }

        Map<String, String> assignments = new HashMap<>();
        for (ExperimentDef exp : experiments) {
            String variantName = shuntUser(userId, exp);
            assignments.put(exp.id(), variantName);
            ctx.getTrace().log(PipelineStage.EXPERIMENT,
                    "User [{}] assigned to Experiment [{}], Variant [{}]", userId, exp.id(), variantName);
        }

        var expConfig = new ExpConfig();
        expConfig.setExperimentAssignments(assignments);
        ctx.setExpConfig(expConfig);
    }

    private String shuntUser(String userId, ExperimentDef exp) {
        String seed = userId + "_" + exp.id();
        int bucket = (int) (Math.abs((long) seed.hashCode()) % TOTAL_BUCKETS);
        if (exp.groups() == null) return "default";
        for (var group : exp.groups()) {
            if (group.isInRange(bucket)) return group.name();
        }
        return "default";
    }
}
