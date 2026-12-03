package com.roost.config;

import com.roost.service.ForYouSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Builds {@link ForYouSettings} from {@code roost.for-you.*} properties,
 * falling back to {@link ForYouSettings#defaults()} for any that are not
 * set. Reading through {@link Environment} keeps the defaults in one place
 * (the record) instead of repeating each literal in an {@code @Value}.
 */
@Configuration
public class ForYouConfig {

    @Bean
    public ForYouSettings forYouSettings(Environment env) {
        ForYouSettings d = ForYouSettings.defaults();
        String p = "roost.for-you.";
        return new ForYouSettings(
                env.getProperty(p + "click-weight", Double.class, d.clickWeight()),
                env.getProperty(p + "save-weight", Double.class, d.saveWeight()),
                env.getProperty(p + "chat-weight", Double.class, d.chatWeight()),
                env.getProperty(p + "application-weight", Double.class, d.applicationWeight()),
                env.getProperty(p + "decay-days", Double.class, d.decayDays()),
                env.getProperty(p + "window-days", Integer.class, d.windowDays()),
                env.getProperty(p + "max-events", Integer.class, d.maxEvents()),
                env.getProperty(p + "cluster-radius-meters", Double.class, d.clusterRadiusMeters()),
                env.getProperty(p + "max-anchors", Integer.class, d.maxAnchors()),
                env.getProperty(p + "min-anchor-weight", Double.class, d.minAnchorWeight()),
                env.getProperty(p + "seen-penalty", Double.class, d.seenPenalty()),
                env.getProperty(p + "candidate-limit", Integer.class, d.candidateLimit()));
    }
}
