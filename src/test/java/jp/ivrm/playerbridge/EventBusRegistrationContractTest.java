package jp.ivrm.playerbridge;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for every listener object that {@link IvrmPlayerBridge}
 * hands to {@code NeoForge.EVENT_BUS.register(...)}.
 *
 * <p>NeoForge's event bus refuses to register an object that
 * declares no {@code @SubscribeEvent} method at all: registration
 * throws {@code IllegalArgumentException} ("... has no
 * {@code @SubscribeEvent} methods, but register was called
 * anyway"). Because every module initializer in the bridge is
 * fail-soft, that exception silently disables the whole module —
 * exactly what happened to the Exchange module in production
 * (ivrm-mcmod #42): {@code NeoForgeExchangeCommands} was missing
 * the annotation, so {@code /ivrmexchange} was never registered
 * even though the module reported itself enabled in config.</p>
 *
 * <p>The unit-test source set deliberately runs on a standalone
 * classpath (JUnit + Gson + SLF4J only, see build.gradle), so the
 * listener classes cannot be loaded reflectively — their method
 * signatures reference NeoForge / Minecraft types. This test
 * therefore parses the compiled {@code .class} bytes with the
 * JDK Class-File API instead, which verifies exactly what ships
 * in the jar without loading any of those types.</p>
 *
 * <p>Two rules per registered listener class:</p>
 * <ol>
 *   <li>it declares at least one {@code @SubscribeEvent} method
 *       (the precondition {@code EventBus.register} enforces), and</li>
 *   <li>every method whose single parameter is an event type is
 *       annotated {@code @SubscribeEvent} (an unannotated handler
 *       would never be invoked — a silent dead feature).</li>
 * </ol>
 *
 * <p>When a new listener is registered in {@link IvrmPlayerBridge},
 * add its class to {@link #REGISTERED_LISTENERS}.</p>
 */
class EventBusRegistrationContractTest {

    private static final String SUBSCRIBE_EVENT_DESCRIPTOR =
            "Lnet/neoforged/bus/api/SubscribeEvent;";

    /** Internal names of the classes registered on the game event bus. */
    private static final List<String> REGISTERED_LISTENERS = List.of(
            "jp/ivrm/playerbridge/activity/NeoForgeActivityEvents",
            "jp/ivrm/playerbridge/activity/FtbQuestsActivityEvents",
            "jp/ivrm/playerbridge/presentation/NeoForgePresentation",
            "jp/ivrm/playerbridge/periodquests/NeoForgePeriodQuests",
            "jp/ivrm/playerbridge/exchange/NeoForgeExchangeCommands");

    @Test
    void everyRegisteredListenerSatisfiesTheEventBusContract() throws IOException {
        for (String internalName : REGISTERED_LISTENERS) {
            ClassModel model = parseClass(internalName);
            int subscribeEventMethods = 0;
            List<String> unannotatedHandlers = new ArrayList<>();
            for (MethodModel method : model.methods()) {
                if (hasSubscribeEvent(method)) {
                    subscribeEventMethods++;
                    continue;
                }
                String name = method.methodName().stringValue();
                if (name.startsWith("<")) {
                    continue;
                }
                if (isSingleEventParameter(method.methodType().stringValue())) {
                    unannotatedHandlers.add(name + " " + method.methodType().stringValue());
                }
            }
            assertTrue(subscribeEventMethods > 0,
                    internalName + " declares no @SubscribeEvent method;"
                            + " NeoForge.EVENT_BUS.register would throw IllegalArgumentException");
            assertTrue(unannotatedHandlers.isEmpty(),
                    internalName + " has event handler methods without @SubscribeEvent: "
                            + unannotatedHandlers);
        }
    }

    private static ClassModel parseClass(String internalName) throws IOException {
        String resource = "/" + internalName + ".class";
        try (InputStream stream =
                     EventBusRegistrationContractTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "compiled class not on the test classpath: " + resource);
            return ClassFile.of().parse(stream.readAllBytes());
        }
    }

    private static boolean hasSubscribeEvent(MethodModel method) {
        return method.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(attribute -> attribute.annotations().stream()
                        .anyMatch(annotation -> SUBSCRIBE_EVENT_DESCRIPTOR.equals(
                                annotation.className().stringValue())))
                .orElse(false);
    }

    /**
     * Whether the method descriptor has exactly one parameter and
     * that parameter is an object type whose simple name marks it
     * as an event (for nested event classes such as
     * {@code PlayerEvent$PlayerLoggedInEvent} the outer class name
     * carries the "Event" marker, e.g. also
     * {@code FTBQuestsEvent$QuestProgress}).
     */
    private static boolean isSingleEventParameter(String descriptor) {
        String parameters = descriptor.substring(
                descriptor.indexOf('(') + 1, descriptor.indexOf(')'));
        List<String> types = splitTypes(parameters);
        if (types.size() != 1) {
            return false;
        }
        String type = types.get(0);
        if (!type.startsWith("L") || !type.endsWith(";")) {
            return false;
        }
        String internalName = type.substring(1, type.length() - 1);
        String simpleName = internalName.substring(internalName.lastIndexOf('/') + 1);
        return simpleName.contains("Event");
    }

    /** Splits a descriptor parameter list into individual type descriptors. */
    private static List<String> splitTypes(String parameters) {
        List<String> types = new ArrayList<>();
        int index = 0;
        while (index < parameters.length()) {
            int start = index;
            while (parameters.charAt(index) == '[') {
                index++;
            }
            if (parameters.charAt(index) == 'L') {
                index = parameters.indexOf(';', index) + 1;
            } else {
                index++;
            }
            types.add(parameters.substring(start, index));
        }
        return types;
    }
}
