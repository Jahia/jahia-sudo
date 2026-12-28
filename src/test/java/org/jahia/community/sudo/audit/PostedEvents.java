package org.jahia.community.sudo.audit;

import org.osgi.service.event.Event;
import org.osgi.service.event.EventAdmin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/** An event bus that keeps the security events of a test. */
public final class PostedEvents implements EventAdmin {

    private final List<Event> events = new ArrayList<>();

    /** @return the component to give to a class under test; it posts its events here */
    public SecurityEvents on(LongSupplier clock) {
        return new SecurityEvents(this, clock);
    }

    @Override
    public void postEvent(Event event) {
        events.add(event);
    }

    @Override
    public void sendEvent(Event event) {
        throw new AssertionError("A security event must not be synchronous");
    }

    /** @return the type of each event, without the prefix of the topic */
    public List<String> types() {
        List<String> types = new ArrayList<>();
        events.forEach(event -> types.add(event.getTopic().substring(SecurityEvents.TOPIC_PREFIX.length())));
        return types;
    }

    /** @return the fields of the last event, sorted by name, without the topic that OSGi adds */
    public Map<String, Object> last() {
        Event event = events.get(events.size() - 1);
        Map<String, Object> fields = new TreeMap<>();
        for (String name : event.getPropertyNames()) {
            if (!"event.topics".equals(name)) {
                fields.put(name, event.getProperty(name));
            }
        }
        return fields;
    }
}
