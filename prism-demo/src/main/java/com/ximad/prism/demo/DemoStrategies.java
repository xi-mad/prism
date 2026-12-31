package com.ximad.prism.demo;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.core.model.UserProfile;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry.Parameter;
import com.ximad.prism.engine.PluginRegistry.Parameterized;
import com.ximad.prism.plugin.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.StructuredTaskScope;

@Configuration(proxyBeanMethods = false)
public class DemoStrategies {
    private static final Logger log = LoggerFactory.getLogger(DemoStrategies.class);

    // --- Feature ---
    @Bean("RequestFeatures")
    IFeatureStrategy requestFeatures() {
        return (request, params) -> Map.of("hasCity", request.cityId() == null ? 0 : 1);
    }

    // --- Profile ---
    @Bean("AttributeProfile")
    IProfileStrategy attributeProfile() {
        return (ctx, cfg) -> ctx.setUserProfile(new UserProfile(
                List.of("Tech"), new float[]{0.5f, 0.8f},
                Set.of("hated-job-123"), Set.of("INTENT_JOB_SEEKING"), "Shanghai"));
    }

    @Bean("MockProfile")
    IProfileStrategy mockProfile() {
        return (ctx, cfg) -> {
            String userId = ctx.getRequest().userId();
            try (var scope = StructuredTaskScope.open(
                    StructuredTaskScope.Joiner.awaitAll(), c -> c.withTimeout(Duration.ofMillis(50)))) {
                var interestsTask = scope.fork(() -> {
                    ctx.getTrace().log(PipelineStage.PROFILE, "get user: {} interests", userId);
                    return List.of("java");
                });
                var vectorTask = scope.fork(() -> {
                    ctx.getTrace().log(PipelineStage.PROFILE, "get user: {} vector", userId);
                    return new float[]{0.1f, 0.2f};
                });
                scope.join();
                ctx.setUserProfile(new UserProfile(
                        interestsTask.get(), vectorTask.get(), Set.of(), Set.of("JOB_HIRED"), "Beijing"));
                ctx.getTrace().log(PipelineStage.PROFILE, "get user: {} profile success", userId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Profile interrupted", e);
            } catch (Exception e) {
                ctx.setUserProfile(new UserProfile(List.of(), new float[0], Set.of(), Set.of(), "Unknown"));
                log.error("get user profile failed", e);
                ctx.getTrace().log(PipelineStage.PROFILE, "get user: {} profile failed", userId);
            }
        };
    }

    // --- Recall ---
    @Bean("HotRecall")
    IRecallStrategy hotRecall() {
        return recall(Map.of("count", Parameter.integer(50, 0)), (ctx, cfg) -> {
            int count = (int) cfg.params().getOrDefault("count", 50);
            var items = new ArrayList<RecommendItem>(count);
            for (int i = 0; i < count; i++) {
                var item = new RecommendItem("hot-item-" + i, "JOB");
                item.setScore(0.9 - (i * 0.001));
                item.addReason("HOT", "全网最热门职位 #" + (i + 1));
                item.getFeatures().put("click_count", 10000 - i * 100);
                items.add(item);
            }
            return items;
        });
    }

    @Bean("CFRecall")
    IRecallStrategy cfRecall() {
        return recall(Map.of("count", Parameter.integer(40, 0)), (ctx, cfg) -> {
            int count = (int) cfg.params().getOrDefault("count", 40);
            var items = new ArrayList<RecommendItem>(count);
            for (int i = 0; i < count; i++) {
                var item = new RecommendItem("cf-item-" + i, "JOB");
                item.setScore(0.85 - (i * 0.005));
                item.addReason("CF", "基于您感兴趣的类似职位推荐");
                item.getFeatures().put("similarity", 0.95 - i * 0.01);
                items.add(item);
            }
            return items;
        });
    }

    @Bean("NewItemRecall")
    IRecallStrategy newItemRecall() {
        return recall(Map.of("count", Parameter.integer(30, 0)), (ctx, cfg) -> {
            int count = (int) cfg.params().getOrDefault("count", 30);
            long now = System.currentTimeMillis();
            var items = new ArrayList<RecommendItem>(count);
            for (int i = 0; i < count; i++) {
                var item = new RecommendItem("new-item-" + i, "JOB");
                item.setScore(0.8 - (i * 0.01));
                item.addReason("NEW", "最新发布");
                item.getFeatures().put("publish_time", now - (long) i * 3600000);
                items.add(item);
            }
            return items;
        });
    }

    @Bean("VectorRecall")
    IRecallStrategy vectorRecall() {
        return (ctx, cfg) -> {
            var items = new ArrayList<RecommendItem>(20);
            for (int i = 0; i < 20; i++) {
                var item = new RecommendItem("vector-item-" + i, "JOB");
                item.addReason("FUZZY", "From VectorRecall #" + i);
                items.add(item);
            }
            return items;
        };
    }

    @Bean("UserInterestRecall")
    IRecallStrategy userInterestRecall() {
        return (ctx, cfg) -> {
            try { Thread.sleep(10); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interest recall interrupted", e);
            }
            var items = new ArrayList<RecommendItem>(15);
            for (int i = 0; i < 15; i++) {
                var item = new RecommendItem("interest-item-" + i, "JOB");
                item.addReason("INTEREST", "From UserInterestRecall #" + i);
                items.add(item);
            }
            return items;
        };
    }

    @Bean("CrossDomainRecall")
    IRecallStrategy crossDomainRecall() {
        return recall(Map.of("target_biz", Parameter.string("HOUSE")), (ctx, cfg) -> {
            String targetBiz = (String) cfg.params().getOrDefault("target_biz", "HOUSE");
            var items = new ArrayList<RecommendItem>(10);
            for (int i = 0; i < 10; i++) {
                var item = new RecommendItem(targetBiz.toLowerCase() + "-cross-" + i, targetBiz);
                item.addReason("CROSS", "From CrossDomainRecall #" + i);
                items.add(item);
            }
            return items;
        });
    }

    // --- Filter ---
    @Bean("BlacklistFilter")
    IFilterStrategy blacklistFilter() {
        return (ctx, item, cfg) -> {
            var negative = ctx.getUserProfile().getNegativeFeedback();
            return negative != null && negative.contains(item.getId())
                    ? new FilterResult(false, "In user blacklist")
                    : new FilterResult(true, null);
        };
    }

    @Bean("CityFilter")
    IFilterStrategy cityFilter() {
        return filter(Map.of("force_match", Parameter.bool(false)), (ctx, item, cfg) -> {
            String userCity = ctx.getUserProfile().getLocation();
            String itemCity = (String) item.getFeatures().getOrDefault("city", userCity);
            if (userCity != null && !userCity.equals("Unknown") && !userCity.equals(itemCity)
                    && (boolean) cfg.params().getOrDefault("force_match", false)) {
                return new FilterResult(false, "City mismatch: user=" + userCity + ", item=" + itemCity);
            }
            return new FilterResult(true, null);
        });
    }

    @Bean("ExposureFilter")
    IFilterStrategy exposureFilter() {
        return (ctx, item, cfg) -> {
            if (ctx.getExposureHistory() != null && ctx.getExposureHistory().contains(item.getId())) {
                ctx.getTrace().log(PipelineStage.FILTER,
                        "Item [{}] filtered out due to previous exposure in this session/cache", item.getId());
                return new FilterResult(false, "Already Exposed");
            }
            return new FilterResult(true, null);
        };
    }

    @Bean("RiskFilter")
    IFilterStrategy riskFilter() {
        return (ctx, item, cfg) -> {
            if ((Boolean) item.getFeatures().getOrDefault("is_risk", false)) {
                return new FilterResult(false, "Risk content detected");
            }
            if (item.getId().hashCode() % 100 < 5) {
                return new FilterResult(false, "Random risk check failed");
            }
            return new FilterResult(true, null);
        };
    }

    // --- Rank & Inference ---
    @Bean("LinearModel")
    InferenceClient linearModel() {
        return batch -> batch.stream().map(row -> row.score()
                + 0.01 * ((Number) row.features().getOrDefault("hasCity", 0)).doubleValue()
                + 0.001 * ((Number) row.features().getOrDefault("click_count", 0)).doubleValue()).toList();
    }

    @Bean("MMoERank")
    IRankStrategy mmoeRank() {
        return rank(Map.of("calibration", Parameter.numberMap()), (ctx, cfg) -> {
            for (var item : ctx.getCandidates()) {
                double score = Math.random() * 10 + Math.random() * 2.5;
                double calib = 1;
                if (cfg.params().get("calibration") instanceof Map<?, ?> factors
                        && factors.get(item.getBizType()) instanceof Number factor) {
                    calib = factor.doubleValue();
                }
                item.setScore(score * calib);
            }
            ctx.getCandidates().sort(Comparator.comparingDouble(RecommendItem::getScore).reversed());
        });
    }

    @Bean("SimpleRank")
    IRankStrategy simpleRank() {
        return (ctx, cfg) -> {
            for (var item : ctx.getCandidates()) item.setScore(Math.random() * 100);
            ctx.getCandidates().sort(Comparator.comparingDouble(RecommendItem::getScore).reversed());
        };
    }

    @Bean("XGBoostRank")
    IRankStrategy xgboostRank() {
        return (ctx, cfg) -> {
            for (var item : ctx.getCandidates()) {
                double userFactor = item.getId().hashCode() % 10 / 10.0;
                double itemFactor = item.getBizType().length() / 10.0;
                item.setScore((userFactor + itemFactor) / 2.0 * Math.random());
                item.getFeatures().put("model_v", "xgboost_20231015");
            }
            ctx.getCandidates().sort(Comparator.comparingDouble(RecommendItem::getScore).reversed());
        };
    }

    // --- Rerank ---
    @Bean("BusinessRuleRerank")
    IRerankStrategy businessRuleRerank() {
        return rerank(Map.of("boost_id", Parameter.string(null)), (ctx, items, cfg) -> {
            var result = new ArrayList<>(items);
            String boostId = (String) cfg.params().get("boost_id");
            if (boostId != null) {
                result.stream().filter(i -> i.getId().equals(boostId)).findFirst().ifPresent(item -> {
                    result.remove(item);
                    result.add(0, item);
                    item.addReason("BOOST", "Operation forced top");
                });
            }
            return result;
        });
    }

    @Bean("DiversityRerank")
    IRerankStrategy diversityRerank() {
        return (ctx, items, cfg) -> {
            var result = new ArrayList<RecommendItem>();
            var window = new HashSet<String>();
            for (var item : items) {
                if (Collections.frequency(new ArrayList<>(window), item.getBizType()) >= 2) {
                    ctx.getTrace().log(PipelineStage.RERANK, "biz type frequency is >= 2, continue");
                    continue;
                }
                result.add(item);
                window.add(item.getBizType());
                if (window.size() > 3) {
                    window.remove(window.iterator().next());
                    ctx.getTrace().log(PipelineStage.RERANK, "Remove item %s from window", window.iterator().next());
                }
            }
            return result;
        };
    }

    @Bean("ExplorationRerank")
    IRerankStrategy explorationRerank() {
        return rerank(Map.of("insert_pos", Parameter.integer(4, 0)), (ctx, items, cfg) -> {
            var result = new ArrayList<>(items);
            var exploreItem = new RecommendItem("explore-" + System.nanoTime(), "JOB");
            exploreItem.addReason("EXPLORE", "Discover New World");
            exploreItem.setScore(999.0);
            int pos = (int) cfg.params().getOrDefault("insert_pos", 4);
            if (result.size() >= pos) {
                result.add(pos, exploreItem);
                ctx.getTrace().log(PipelineStage.RERANK, "Insert exploration item at pos {}", pos);
            } else {
                result.add(exploreItem);
                ctx.getTrace().log(PipelineStage.RERANK, "Insert exploration item at end");
            }
            return result;
        });
    }

    @Bean("TruncateRerank")
    IRerankStrategy truncateRerank() {
        return rerank(Map.of("limit", Parameter.integer(20, 0)), (ctx, items, cfg) -> {
            if (items == null || items.isEmpty()) return items;
            int limit = (int) cfg.params().getOrDefault("limit", 20);
            var result = items.stream().limit(limit).toList();
            var removed = items.stream().skip(limit).map(RecommendItem::getId).toList();
            ctx.getTrace().log(PipelineStage.RERANK, "remove ids: {}", removed);
            return result;
        });
    }

    // --- Hydration ---
    @Bean("DetailHydration")
    IHydrationStrategy detailHydration() {
        return (ctx, items, cfg) -> {
            if (items.isEmpty()) return items;
            log.info("Hydrating {} items with detailed info", items.size());
            for (var item : items) {
                var display = item.getDisplayData();
                display.put("title", "Mock Title for " + item.getId());
                display.put("sub_title", "Mock subtitle content");
                if ("JOB".equals(item.getBizType())) {
                    display.put("salary", "20k-30k");
                    display.put("company", "Mock Tech Co., Ltd.");
                }
            }
            return items;
        };
    }

    @Bean("MockHydration")
    IHydrationStrategy mockHydration() {
        return (ctx, items, cfg) -> items;
    }

    // --- Parameterized lambda adapters ---
    private static IRecallStrategy recall(Map<String, Parameter> schema, IRecallStrategy fn) {
        record Impl(Map<String, Parameter> schema, IRecallStrategy fn) implements IRecallStrategy, Parameterized {
            @Override public List<RecommendItem> recall(RecContext ctx, StepConfig cfg) { return fn.recall(ctx, cfg); }
        }
        return new Impl(schema, fn);
    }

    private static IFilterStrategy filter(Map<String, Parameter> schema, IFilterStrategy fn) {
        record Impl(Map<String, Parameter> schema, IFilterStrategy fn) implements IFilterStrategy, Parameterized {
            @Override public FilterResult filter(RecContext ctx, RecommendItem item, StepConfig cfg) { return fn.filter(ctx, item, cfg); }
        }
        return new Impl(schema, fn);
    }

    private static IRankStrategy rank(Map<String, Parameter> schema, IRankStrategy fn) {
        record Impl(Map<String, Parameter> schema, IRankStrategy fn) implements IRankStrategy, Parameterized {
            @Override public void rank(RecContext ctx, StepConfig cfg) { fn.rank(ctx, cfg); }
        }
        return new Impl(schema, fn);
    }

    private static IRerankStrategy rerank(Map<String, Parameter> schema, IRerankStrategy fn) {
        record Impl(Map<String, Parameter> schema, IRerankStrategy fn) implements IRerankStrategy, Parameterized {
            @Override public List<RecommendItem> process(RecContext ctx, List<RecommendItem> items, StepConfig cfg) {
                return fn.process(ctx, items, cfg);
            }
        }
        return new Impl(schema, fn);
    }
}
