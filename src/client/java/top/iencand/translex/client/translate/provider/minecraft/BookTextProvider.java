package top.iencand.translex.client.translate.provider.minecraft;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;
import top.iencand.translex.client.translate.model.StyledTextDocument;
import top.iencand.translex.client.translate.provider.TextProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapter for writable and written book pages.
 *
 * <p>Applying a result copies the stack and replaces only its book page
 * component. Translation requests and live UI state remain outside this
 * adapter.</p>
 */
public final class BookTextProvider implements TextProvider<ItemStack> {

    @Override
    public boolean supports(ItemStack source) {
        return source != null
                && (source.get(DataComponents.WRITABLE_BOOK_CONTENT) != null
                || source.get(DataComponents.WRITTEN_BOOK_CONTENT) != null);
    }

    @Override
    public StyledTextDocument extract(ItemStack source) {
        if (source == null) {
            return StyledTextDocument.empty();
        }
        WrittenBookContent written = source.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (written != null) {
            return extract(written);
        }
        WritableBookContent writable = source.get(DataComponents.WRITABLE_BOOK_CONTENT);
        return writable == null ? StyledTextDocument.empty() : extract(writable);
    }

    @Override
    public ItemStack apply(ItemStack source, StyledTextDocument translated) {
        if (source == null || translated == null || !supports(source)) {
            return source;
        }

        ItemStack result = source.copy();
        WrittenBookContent written = source.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (written != null) {
            result.set(DataComponents.WRITTEN_BOOK_CONTENT, apply(written, translated));
            return result;
        }

        WritableBookContent writable = source.get(DataComponents.WRITABLE_BOOK_CONTENT);
        if (writable != null) {
            result.set(DataComponents.WRITABLE_BOOK_CONTENT, apply(writable, translated));
        }
        return result;
    }

    public static StyledTextDocument extract(WritableBookContent content) {
        if (content == null) {
            return StyledTextDocument.empty();
        }
        List<Component> pages = new ArrayList<>();
        content.getPages(false).map(Component::literal).forEach(pages::add);
        return MinecraftTextAdapter.fromComponents(pages);
    }

    public static StyledTextDocument extractWritable(WritableBookContent content) {
        return extract(content);
    }

    public static StyledTextDocument extract(WrittenBookContent content) {
        return content == null
                ? StyledTextDocument.empty()
                : MinecraftTextAdapter.fromComponents(content.getPages(false));
    }

    public static StyledTextDocument extractWritten(WrittenBookContent content) {
        return extract(content);
    }

    public static WritableBookContent apply(WritableBookContent source, StyledTextDocument translated) {
        if (source == null || translated == null) {
            return source;
        }
        List<Filterable<String>> pages = new ArrayList<>();
        for (Component page : MinecraftTextAdapter.toComponents(translated)) {
            pages.add(Filterable.passThrough(page.getString()));
        }
        return source.withReplacedPages(pages);
    }

    public static WritableBookContent applyWritable(WritableBookContent source, StyledTextDocument translated) {
        return apply(source, translated);
    }

    public static WrittenBookContent apply(WrittenBookContent source, StyledTextDocument translated) {
        if (source == null || translated == null) {
            return source;
        }
        List<Filterable<Component>> pages = new ArrayList<>();
        for (Component page : MinecraftTextAdapter.toComponents(translated)) {
            pages.add(Filterable.passThrough(page));
        }
        return source.withReplacedPages(pages);
    }

    public static WrittenBookContent applyWritten(WrittenBookContent source, StyledTextDocument translated) {
        return apply(source, translated);
    }
}
