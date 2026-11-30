package com.foremen.service.ai;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.AiFeatureConfigDao;
import com.foremen.dao.model.AiFeatureConfigEntity;

/** Inserts a config row for every catalog feature that does not have one yet. */
@Component
public class AiFeatureConfigSeeder implements ApplicationRunner {

    private final AiFeatureConfigDao dao;
    private final AiFeatureCatalog catalog;

    public AiFeatureConfigSeeder(AiFeatureConfigDao dao, AiFeatureCatalog catalog) {
        this.dao = dao;
        this.catalog = catalog;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (AiFeatureCatalog.Definition definition : catalog.definitions()) {
            if (dao.findByCode(definition.code()).isEmpty()) {
                AiFeatureConfigEntity row = new AiFeatureConfigEntity();
                row.setCode(definition.code());
                dao.save(row);
            }
        }
    }
}
