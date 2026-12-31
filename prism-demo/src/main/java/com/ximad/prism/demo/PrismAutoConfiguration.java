package com.ximad.prism.demo;

import com.ximad.prism.Prism;
import com.ximad.prism.plugin.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class PrismAutoConfiguration {
    @Bean
    Prism prism(
            Map<String, IExperimentStrategy> experiments,
            Map<String, IProfileStrategy> profiles,
            Map<String, IRecallStrategy> recalls,
            Map<String, IFilterStrategy> filters,
            Map<String, IRankStrategy> ranks,
            Map<String, IRerankStrategy> reranks,
            Map<String, IHydrationStrategy> hydrations,
            Map<String, IFeatureStrategy> features,
            Map<String, IFusionStrategy> fusions,
            Map<String, InferenceClient> models,
            Map<String, IPipelineInterceptor> interceptors
    ) {
        return Prism.builder()
                .withBuiltins()
                .experiments(experiments)
                .profiles(profiles)
                .recalls(recalls)
                .filters(filters)
                .ranks(ranks)
                .reranks(reranks)
                .hydrations(hydrations)
                .features(features)
                .fusions(fusions)
                .models(models)
                .interceptors(interceptors)
                .build();
    }
}
