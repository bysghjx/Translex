package top.iencand.translex.client.mixin;

import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 读取原始书本页面；翻译结果只通过 BookViewScreen#setBookAccess 回写。
 */
@Mixin(BookViewScreen.class)
public interface BookViewScreenAccessor {

    @Accessor("bookAccess")
    BookViewScreen.BookAccess translex$getBookAccess();
}
