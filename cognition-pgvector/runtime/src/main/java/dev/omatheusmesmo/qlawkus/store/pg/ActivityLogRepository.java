package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import io.quarkus.hibernate.orm.panache.PanacheQuery;
import io.quarkus.panache.common.Page;

/**
 * Panache repository for the {@code activity_log} table. Stores identifiers, timing, outcomes,
 * and destinations only.
 */
@ApplicationScoped
public class ActivityLogRepository {

    @Transactional
    public void insert(ActivityEntry entry) {
        ActivityLogEntity entity = new ActivityLogEntity();
        entity.copyFrom(entry);
        entity.persist();
    }

    @Transactional
    public List<ActivityEntry> recent(ActivityQuery query) {
        ActivityQuery effective = query == null ? ActivityQuery.all(ActivityQuery.DEFAULT_LIMIT) : query;
        StringBuilder where = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        if (effective.kind() != null) {
            where.append("kind = :kind");
            params.put("kind", effective.kind().name());
        }
        if (effective.outcome() != null) {
            if (!where.isEmpty()) {
                where.append(" and ");
            }
            where.append("outcome = :outcome");
            params.put("outcome", effective.outcome());
        }
        String hql = where.isEmpty()
                ? "order by occurredAt desc, id desc"
                : where + " order by occurredAt desc, id desc";
        PanacheQuery<ActivityLogEntity> panache = params.isEmpty()
                ? ActivityLogEntity.find(hql)
                : ActivityLogEntity.find(hql, params);
        return panache.page(Page.ofSize(effective.limit())).list().stream()
                .map(ActivityLogEntity::toEntry)
                .toList();
    }

    @Transactional
    public void pruneBefore(Instant cutoff) {
        ActivityLogEntity.delete("occurredAt < ?1", cutoff);
    }

    @Transactional
    public void deleteAll() {
        ActivityLogEntity.deleteAll();
    }
}
