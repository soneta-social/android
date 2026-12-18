package org.telegram.ui.Components;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;

final class SavedRoundPage {
    final ArrayList<TLRPC.Message> messages = new ArrayList<>();
    final int nextOffset;
    final boolean end;

    SavedRoundPage(List<TLRPC.Message> results, int offset, int limit) {
        int cursor = offset;
        for (TLRPC.Message raw : results) {
            if (raw.id <= 0 || cursor != 0 && raw.id >= cursor) continue;
            // Advance even over unavailable items so a filtered page cannot loop.
            cursor = raw.id;
            if (raw.media instanceof TLRPC.TL_messageMediaDocument && !raw.noforwards
                    && raw.media.ttl_seconds == 0 && MessageObject.isRoundVideoDocument(raw.media.document)) {
                messages.add(raw);
            }
        }
        nextOffset = cursor;
        end = cursor == offset || results.size() < limit;
    }
}
