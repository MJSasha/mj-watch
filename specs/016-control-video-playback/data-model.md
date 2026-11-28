# Data Model — Player Refresh

| UI data | Fields and source | Lifetime and validation |
| --- | --- | --- |
| Current title | Existing title, current queue index, optional resolved season and episode | Derived from the active media item. Film labels omit episode metadata. Show only known numbers |
| Episode row | Original queue index, season if resolved, episode label or sanitized file name, current indicator | Derived from selectable queue entries, grouped by known season while maintaining playback targets. At most one row is current |
| Open panel | Episodes, video settings, or tracks, optional submenu, opener and current focus target | UI state only. A submenu returns to its parent. Closing returns to the opener or nearest available control |
| Timeline | Existing position, duration, optional buffered position, and seek preview | Clamp to known bounds. Disable seeking when the current media is not seekable. Opening a panel preserves playback position and timeline bounds |
| Panel background | Optional low-resolution frame snapshot and media/surface ownership | Memory only. Accept only an aligned frame for the current media and panel session. Release on dismissal or playback teardown |

Playback and preference actions keep their existing data sources. Focused and current are separate states so moving the TV highlight does not select an episode. On an accepted switch, update the header and current marker from the active queue item.
