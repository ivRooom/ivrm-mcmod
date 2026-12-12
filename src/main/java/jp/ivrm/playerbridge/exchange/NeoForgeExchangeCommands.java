package jp.ivrm.playerbridge.exchange;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.slf4j.Logger;

/**
 * The {@code /ivrmexchange} commands (ivrm-web #2563 S2):
 * the RCON-callable interface the whitelist agent drives.
 *
 * <pre>
 * ivrmexchange execute &lt;exchangeId&gt; &lt;uuid&gt; &lt;username&gt;
 *     &lt;category&gt; &lt;points&gt; &lt;skill&gt; &lt;xpAmount&gt; &lt;paramsHash&gt;
 * ivrmexchange status &lt;exchangeId&gt; &lt;paramsHash&gt;
 * </pre>
 *
 * <p>Both answer with exactly one machine-readable line,
 * {@code IVRM_EXCHANGE {...}} (see {@link ExchangeOutcome});
 * human-oriented text is never mixed into the response.
 * The command requires the gamemaster permission level, so
 * only operators and RCON can invoke it. Commands execute
 * on the server thread, which is what makes the service's
 * check-deduct-grant sequence atomic.</p>
 */
public final class NeoForgeExchangeCommands {
    private final ExchangeService service;
    private final Logger logger;

    public NeoForgeExchangeCommands(ExchangeJournal journal, Logger logger) {
        this.service = new ExchangeService(new PuffishPmmoGateway(), journal, logger);
        this.logger = logger;
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("ivrmexchange")
                        .requires(Commands.hasPermission(
                                new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                        .then(Commands.literal("execute")
                                .then(Commands.argument("exchangeId", StringArgumentType.word())
                                        .then(Commands.argument("uuid", StringArgumentType.word())
                                                .then(Commands.argument("username", StringArgumentType.word())
                                                        .then(Commands.argument("category", StringArgumentType.word())
                                                                .then(Commands.argument("points",
                                                                                IntegerArgumentType.integer(1, ExchangeParams.MAX_POINTS))
                                                                        .then(Commands.argument("skill", StringArgumentType.word())
                                                                                .then(Commands.argument("xpAmount",
                                                                                                LongArgumentType.longArg(1,
                                                                                                        ExchangeParams.MAX_POINTS
                                                                                                                * ExchangeParams.MAX_XP_PER_POINT))
                                                                                        .then(Commands.argument("paramsHash", StringArgumentType.word())
                                                                                                .executes(this::runExecute))))))))))
                        .then(Commands.literal("status")
                                .then(Commands.argument("exchangeId", StringArgumentType.word())
                                        .then(Commands.argument("paramsHash", StringArgumentType.word())
                                                .executes(this::runStatus)))));
    }

    private int runExecute(CommandContext<CommandSourceStack> context) {
        String exchangeId = StringArgumentType.getString(context, "exchangeId");
        String suppliedHash = StringArgumentType.getString(context, "paramsHash");
        ExchangeOutcome outcome;
        try {
            ExchangeParams params = ExchangeParams.parse(
                    exchangeId,
                    StringArgumentType.getString(context, "uuid"),
                    StringArgumentType.getString(context, "username"),
                    StringArgumentType.getString(context, "category"),
                    IntegerArgumentType.getInteger(context, "points"),
                    StringArgumentType.getString(context, "skill"),
                    LongArgumentType.getLong(context, "xpAmount"));
            outcome = service.execute(params, suppliedHash);
        } catch (IllegalArgumentException exception) {
            outcome = new ExchangeOutcome(exchangeId, suppliedHash,
                    ExchangeOutcome.FAILED, null, exception.getMessage(),
                    "invalid exchange parameters");
        } catch (RuntimeException exception) {
            logger.error("IVRM Exchange execute failed unexpectedly: reasonType={}",
                    exception.getClass().getSimpleName());
            outcome = new ExchangeOutcome(exchangeId, suppliedHash,
                    ExchangeOutcome.PROCESSING, null, "internal_error",
                    "unexpected failure; outcome unknown");
        }
        respond(context, outcome);
        return 1;
    }

    private int runStatus(CommandContext<CommandSourceStack> context) {
        String exchangeId = StringArgumentType.getString(context, "exchangeId");
        String suppliedHash = StringArgumentType.getString(context, "paramsHash");
        ExchangeOutcome outcome;
        try {
            outcome = service.status(exchangeId, suppliedHash);
        } catch (RuntimeException exception) {
            logger.error("IVRM Exchange status failed unexpectedly: reasonType={}",
                    exception.getClass().getSimpleName());
            outcome = new ExchangeOutcome(exchangeId, suppliedHash,
                    ExchangeOutcome.PROCESSING, null, "internal_error",
                    "unexpected failure; outcome unknown");
        }
        respond(context, outcome);
        return 1;
    }

    private void respond(CommandContext<CommandSourceStack> context, ExchangeOutcome outcome) {
        String line = outcome.toResponseLine();
        context.getSource().sendSuccess(() -> Component.literal(line), false);
    }
}
