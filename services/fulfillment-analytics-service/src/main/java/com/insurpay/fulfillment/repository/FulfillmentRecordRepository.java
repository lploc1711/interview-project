package com.insurpay.fulfillment.repository;

import com.insurpay.fulfillment.domain.FulfillmentRecord;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FulfillmentRecordRepository extends JpaRepository<FulfillmentRecord, UUID> {
    List<FulfillmentRecord> findByEventIdOrderByCreatedAtAsc(UUID eventId);
    List<FulfillmentRecord> findByPolicyIdOrderByCreatedAtAsc(UUID policyId);
}
