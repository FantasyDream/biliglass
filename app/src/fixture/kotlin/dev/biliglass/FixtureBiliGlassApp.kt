package dev.biliglass

import dev.biliglass.data.feed.FeedSource
import dev.biliglass.data.feed.FixedFeedSource

/** Test/fixture build application: fixed 500-card feed and playback samples only. */
class FixtureBiliGlassApp : BiliGlassApp() {
    override val feedSource: FeedSource by lazy { FixedFeedSource() }
}
