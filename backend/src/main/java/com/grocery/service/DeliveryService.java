package com.grocery.service;

import java.util.List;
import java.util.Map;

import com.grocery.domain.DeliveryArea;
import com.grocery.domain.Ids;
import com.grocery.domain.Inputs.AreaDetails;
import com.grocery.domain.Serviceability;
import com.grocery.domain.Validate;
import com.grocery.store.Table;

/** The PIN codes the shop delivers to, with each one's fee and delivery window. */
public class DeliveryService {
    private static final String KIND = "PIN";

    private final Table table;
    private final AuditLog audit;

    public DeliveryService(Table table, AuditLog audit) {
        this.table = table;
        this.audit = audit;
    }

    public List<DeliveryArea> areas() {
        return table.list(KIND, DeliveryArea.class, false, 1000);
    }

    public Serviceability check(String rawPin) {
        String pin = Validate.pin(rawPin);
        DeliveryArea area = table.get(KIND, pin, DeliveryArea.class);
        return area != null && area.active()
                ? new Serviceability(pin, true, area.deliveryFee(), area.eta())
                : new Serviceability(pin, false, 0, "");
    }

    public DeliveryArea save(String rawPin, AreaDetails in, String actor) {
        DeliveryArea area = new DeliveryArea(
                Validate.pin(rawPin),
                Validate.whole(in.deliveryFee(), "deliveryFee", 0, 100_000),
                Validate.text(in.eta(), "eta", 1, 60),
                in.active() == null || in.active(),
                Ids.now());
        String detail = "fee " + area.deliveryFee() + ", " + area.eta() + (area.active() ? "" : ", paused");
        table.write(List.of(table.put(KIND, area.id(), area), audit.entry(actor, "PIN_SAVED", area.id(), detail)));
        return area;
    }

    public Map<String, String> remove(String rawPin, String actor) {
        String pin = Validate.pin(rawPin);
        table.write(List.of(table.delete(KIND, pin), audit.entry(actor, "PIN_REMOVED", pin, "")));
        return Map.of("removed", pin);
    }
}
