package com.ximad.prism.strategy.inference;

import com.ximad.prism.plugin.InferenceClient;
import org.springframework.stereotype.Component;
import java.util.List;

/** Local, deterministic example of the batch inference contract. */
@Component("LinearModel")
public class LinearModel implements InferenceClient {
    public List<Double> predict(List<Row> batch) {
        return batch.stream().map(row -> row.score()
                + 0.01 * ((Number) row.features().getOrDefault("hasCity", 0)).doubleValue()
                + 0.001 * ((Number) row.features().getOrDefault("click_count", 0)).doubleValue()).toList();
    }
}
