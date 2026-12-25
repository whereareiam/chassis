package me.whereareiam.chassis.adapter.commandant;

import me.whereareiam.chassis.Extensions;
import me.whereareiam.chassis.exception.ExtensionException;
import me.whereareiam.chassis.model.ExtensionDescriptor;
import me.whereareiam.chassis.model.InstalledExtension;
import me.whereareiam.commandant.key.CommandantKeys;
import me.whereareiam.commandant.model.TranslatableDescription;
import me.whereareiam.semantica.Message;
import me.whereareiam.semantica.MessageKind;
import me.whereareiam.semantica.Value;
import org.incendo.cloud.Command;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.key.CloudKey;
import org.incendo.cloud.permission.PredicatePermission;
import org.incendo.cloud.suggestion.SuggestionProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import static org.incendo.cloud.parser.standard.StringParser.stringParser;

/**
 * The commands that control a host's extensions, mounted under the host's root command with its kind word:
 *
 * <pre>
 * /&lt;root&gt; &lt;kind&gt; list               every installed extension and its state
 * /&lt;root&gt; &lt;kind&gt; info &lt;id&gt;          its descriptor, state, and why it waits or failed
 * /&lt;root&gt; &lt;kind&gt; enable &lt;id&gt;        turns it on, kept across restarts, and starts it
 * /&lt;root&gt; &lt;kind&gt; disable &lt;id&gt;       turns it off; its dependents wait
 * /&lt;root&gt; &lt;kind&gt; reload &lt;id&gt;        loads it again from its jar
 * /&lt;root&gt; &lt;kind&gt; rescan             installs jars added since, starts what can start
 * </pre>
 *
 * <pre>{@code
 * ExtensionCommands.builder(manager, () -> modules, "arbor", "module")
 *         .permissions((sender, permission) -> sender.hasPermission(permission))
 *         .replies(messenger::send)
 *         .keys("arbor.module.")
 *         .topic("arbor.topic.server")
 *         .changes(scheduler.async())
 *         .build()
 *         .register();
 * }</pre>
 *
 * <p>Each command needs the permission {@code <root>.command.<kind>.<name>}, such as {@code arbor.command.module.list},
 * which the host checks itself. A change (enable, disable, reload, rescan) runs on the executor the host gives, since
 * starting or stopping an extension may take a while, and its answer is sent from there. Each command carries
 * Commandant's definition id {@code <kind>-<name>}, so a host can word, alias or hide it with Commandant's
 * definitions.</p>
 *
 * <p>Every answer is a Semantica {@link Message}: its key is the host's prefix followed by the message, and its values
 * are named and typed, so the host's catalog words it in each sender's language. The host writes these messages in its
 * translations; Chassis ships no wording:</p>
 *
 * <table>
 *   <caption>Messages and their arguments</caption>
 *   <tr><th>Message</th><th>Arguments</th><th>Sent</th></tr>
 *   <tr><td>{@code list.body}</td><td>{@code count}, {@code extensions}</td><td>for {@code list}</td></tr>
 *   <tr><td>{@code list.line}</td><td>{@code id}, {@code version}, {@code state}, {@code reason}</td><td>for each installed extension, in {@code extensions}</td></tr>
 *   <tr><td>{@code list.empty}</td><td></td><td>instead of the list, when none is installed</td></tr>
 *   <tr><td>{@code info}</td><td>{@code id}, {@code version}, {@code state}, {@code reason}, {@code name}, {@code description}, {@code authors}, {@code jar}</td><td>for {@code info}</td></tr>
 *   <tr><td>{@code enabled}</td><td>{@code id}, {@code version}, {@code state}, {@code reason}</td><td>after {@code enable}</td></tr>
 *   <tr><td>{@code disabled}</td><td>{@code id}, {@code version}, {@code state}, {@code reason}</td><td>after {@code disable}</td></tr>
 *   <tr><td>{@code reloaded}</td><td>{@code id}, {@code version}, {@code state}, {@code reason}</td><td>after {@code reload}</td></tr>
 *   <tr><td>{@code rescanned}</td><td>{@code count}</td><td>after {@code rescan}</td></tr>
 *   <tr><td>{@code unknown}</td><td>{@code id}</td><td>when no extension has the id</td></tr>
 *   <tr><td>{@code refused}</td><td>{@code id}, {@code why}</td><td>when a change could not be made</td></tr>
 *   <tr><td>{@code state.enabled}, {@code state.disabled}, {@code state.waiting}, {@code state.failed}</td><td></td><td>as the value of {@code state}</td></tr>
 *   <tr><td>{@code reason}</td><td>{@code why}</td><td>as the value of {@code reason} of a waiting or failed extension; an empty component otherwise</td></tr>
 *   <tr><td>{@code description.list}, {@code description.info}, {@code description.enable}, {@code description.disable}, {@code description.reload}, {@code description.rescan}</td><td></td><td>as each command's description, which Commandant's help shows</td></tr>
 * </table>
 *
 * <p>Each answer says what it is to its reader ({@link MessageKind}), so the host's messenger puts its frame around it:
 * {@code list.body} and {@code info} are sheets, {@code unknown} and {@code refused} refusals, the others answers. A
 * refusal and an answer are about the host's {@link Builder#topic topic}.</p>
 *
 * <p>{@code count} is a number, so a translation may choose a plural form by it; {@code extensions} is the lines, one below another; {@code state} and {@code reason} are
 * messages themselves, translated with the answer ({@code reason} is empty text when there is none); every other value
 * is text: {@code why} is what the extension waits for, why it failed, or why a change was refused, as Chassis words it;
 * {@code authors} is empty when the descriptor names none.</p>
 *
 * @param <S> the host's sender
 */
public final class ExtensionCommands<S> {
	private final @NotNull CommandManager<S> manager;
	private final @NotNull Supplier<Extensions> extensions;
	private final @NotNull String root;
	private final @NotNull String kind;
	private final @NotNull BiPredicate<S, String> permissions;
	private final @NotNull BiConsumer<S, Message> replies;
	private final @NotNull String keys;
	private final @NotNull String topic;
	private final @NotNull Executor changes;

	private ExtensionCommands(Builder<S> builder) {
		this.manager = builder.manager;
		this.extensions = builder.extensions;
		this.root = builder.root;
		this.kind = builder.kind;
		this.permissions = builder.permissions;
		this.replies = builder.replies;
		this.keys = builder.keys;
		this.topic = builder.topic == null ? builder.keys + "topic" : builder.topic;
		this.changes = builder.changes;
	}

	/**
	 * Starts the commands.
	 *
	 * @param manager    the host's Cloud command manager
	 * @param extensions the host's extensions, asked at every command, so that the host may start them later
	 * @param root       the host's root command, such as {@code arbor}
	 * @param kind       the host's word for its extensions, such as {@code module}
	 * @param <S>        the host's sender
	 * @return the builder
	 */
	public static <S> @NotNull Builder<S> builder(
			@NotNull CommandManager<S> manager,
			@NotNull Supplier<Extensions> extensions,
			@NotNull String root,
			@NotNull String kind
	) {
		return new Builder<>(manager, extensions, root, kind);
	}

	/**
	 * Registers the six commands with the manager.
	 */
	public void register() {
		manager.command(command("list").handler(context -> list(context.sender())));
		manager.command(command("info")
				.required("id", stringParser(), ids())
				.handler(context -> info(context.sender(), context.get("id"))));
		manager.command(command("enable")
				.required("id", stringParser(), ids())
				.handler(context -> change(context.sender(), context.get("id"), Change.ENABLE)));
		manager.command(command("disable")
				.required("id", stringParser(), ids())
				.handler(context -> change(context.sender(), context.get("id"), Change.DISABLE)));
		manager.command(command("reload")
				.required("id", stringParser(), ids())
				.handler(context -> change(context.sender(), context.get("id"), Change.RELOAD)));
		manager.command(command("rescan").handler(context -> rescan(context.sender())));
	}

	private Command.Builder<S> command(String name) {
		String permission = root + ".command." + kind + "." + name;

		return manager.commandBuilder(root)
				.literal(kind)
				.literal(name)
				.commandDescription(TranslatableDescription.of(Message.of(keys + "description." + name)))
				.meta(CommandantKeys.DEFINITION_ID, kind + "-" + name)
				// Named by its node, so that a sender refused it is told which.
				.permission(PredicatePermission.<S>of(CloudKey.of(permission), sender -> permissions.test(sender, permission)));
	}

	private SuggestionProvider<S> ids() {
		return SuggestionProvider.blockingStrings((context, input) -> extensions.get().list().stream().map(InstalledExtension::getId).toList());
	}

	private void list(S sender) {
		List<InstalledExtension> installed = extensions.get().list();
		if (installed.isEmpty()) {
			answer(sender, message("list.empty"));
			return;
		}

		List<Value> lines = new ArrayList<>();
		for (InstalledExtension extension : installed) {
			if (!lines.isEmpty()) lines.add(Value.text("\n"));
			lines.add(Value.nested(described(extension, message("list.line"))));
		}

		sheet(sender, message("list.body").with("count", installed.size()).with("extensions", Value.joined(lines)));
	}

	private void info(S sender, String id) {
		extensions.get().find(id).ifPresentOrElse(extension -> {
			ExtensionDescriptor descriptor = extension.getDescriptor();
			sheet(sender, described(extension, message("info"))
					.with("name", descriptor == null ? extension.getId() : descriptor.getName())
					.with("description", descriptor == null || descriptor.getDescription() == null ? "" : descriptor.getDescription())
					.with("authors", descriptor == null ? "" : String.join(", ", descriptor.getAuthors()))
					.with("jar", extension.getJar().getFileName().toString()));
		}, () -> refuse(sender, message("unknown").with("id", id)));
	}

	private void change(S sender, String id, Change change) {
		changes.execute(() -> {
			try {
				InstalledExtension extension = switch (change) {
					case ENABLE -> extensions.get().enable(id);
					case DISABLE -> extensions.get().disable(id);
					case RELOAD -> extensions.get().reload(id);
				};
				String done = switch (change) {
					case ENABLE -> "enabled";
					case DISABLE -> "disabled";
					case RELOAD -> "reloaded";
				};
				answer(sender, described(extension, message(done)));
			} catch (ExtensionException e) {
				if (extensions.get().find(id).isEmpty()) refuse(sender, message("unknown").with("id", id));
				else refuse(sender, message("refused").with("id", id).with("why", String.valueOf(e.getMessage())));
			}
		});
	}

	private void rescan(S sender) {
		changes.execute(() -> answer(sender, message("rescanned").with("count", extensions.get().rescan().size())));
	}

	// The values every answer about one extension carries.
	private Message described(InstalledExtension extension, Message message) {
		ExtensionDescriptor descriptor = extension.getDescriptor();

		return reason(extension, message
				.with("id", extension.getId())
				.with("version", descriptor == null ? "" : descriptor.getVersion().toString())
				.with("state", Message.of(keys + "state." + extension.getState().name().toLowerCase(Locale.ROOT))));
	}

	private Message reason(InstalledExtension extension, Message message) {
		String why = switch (extension.getState()) {
			case WAITING -> String.join(", ", extension.getWaitingFor());
			case FAILED -> extension.getFailure() == null ? "" : String.valueOf(extension.getFailure().getMessage());
			default -> "";
		};
		if (why.isEmpty()) return message.with("reason", "");

		return message.with("reason", Message.of(keys + "reason").with("why", why));
	}

	private Message message(String name) {
		return Message.of(keys + name);
	}

	private void answer(S sender, Message message) {
		replies.accept(sender, message.as(MessageKind.ANSWER, topic));
	}

	private void refuse(S sender, Message message) {
		replies.accept(sender, message.as(MessageKind.REFUSAL, topic));
	}

	private void sheet(S sender, Message message) {
		replies.accept(sender, message.as(MessageKind.SHEET));
	}

	private enum Change {
		ENABLE,
		DISABLE,
		RELOAD
	}

	/**
	 * Builds the commands.
	 *
	 * @param <S> the host's sender
	 */
	public static final class Builder<S> {
		private final CommandManager<S> manager;
		private final Supplier<Extensions> extensions;
		private final String root;
		private final String kind;
		private BiPredicate<S, String> permissions = (sender, permission) -> false;
		private BiConsumer<S, Message> replies = (sender, message) -> {
		};
		private Executor changes = Runnable::run;
		private String keys;
		private @Nullable String topic;

		private Builder(CommandManager<S> manager, Supplier<Extensions> extensions, String root, String kind) {
			this.manager = manager;
			this.extensions = extensions;
			this.root = root;
			this.kind = kind;
			this.keys = root + "." + kind + ".";
		}

		/**
		 * Decides whether a sender holds a permission; nobody does when it is not set.
		 *
		 * @param permissions the check
		 * @return this builder
		 */
		public @NotNull Builder<S> permissions(@NotNull BiPredicate<S, String> permissions) {
			this.permissions = permissions;

			return this;
		}

		/**
		 * Sends an answer to a sender, such as through the host's Keystone messenger, which words it in the sender's
		 * language.
		 *
		 * @param replies sends it
		 * @return this builder
		 */
		public @NotNull Builder<S> replies(@NotNull BiConsumer<S, Message> replies) {
			this.replies = replies;

			return this;
		}

		/**
		 * Gives the prefix of every answer's translation key, ending with a dot; {@code <root>.<kind>.} when it is not
		 * set, such as {@code arbor.module.}, so the list is {@code arbor.module.list.body}.
		 *
		 * @param keys the prefix
		 * @return this builder
		 */
		public @NotNull Builder<S> keys(@NotNull String keys) {
			this.keys = keys;

			return this;
		}

		/**
		 * Gives the key of the text that says what the answers are about, such as {@code arbor.topic.server}; the
		 * {@link #keys prefix} followed by {@code topic} when it is not set.
		 *
		 * @param topic the key
		 * @return this builder
		 */
		public @NotNull Builder<S> topic(@NotNull String topic) {
			this.topic = topic;

			return this;
		}

		/**
		 * Gives the executor changes run on; the caller's thread when it is not set.
		 *
		 * @param changes the executor
		 * @return this builder
		 */
		public @NotNull Builder<S> changes(@NotNull Executor changes) {
			this.changes = changes;

			return this;
		}

		/**
		 * Builds the commands; {@link ExtensionCommands#register()} registers them.
		 *
		 * @return the commands
		 */
		public @NotNull ExtensionCommands<S> build() {
			return new ExtensionCommands<>(this);
		}
	}
}
