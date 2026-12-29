---
paths:
  - "app/src/main/res/**"
  - "app/src/main/java/app/visor/*Activity.kt"
  - "app/src/main/java/app/visor/*Screen.kt"
  - "app/src/main/java/app/visor/*Sheet.kt"
  - "app/src/main/java/app/visor/{Rows,Home,Videos,Settings,Protection,Look,SaveButton,Library,Details,Options,Prompts,Notices}.kt"
---

# Interface

- Oriel is calm and truly minimal. Reuse the theme's colours, type, spacing, icons and components (`Rows.kt` is the one list and sheet design). No new colour or decoration without the owner's yes.
- Cover loading, empty, error, success and disabled states where they can occur.
- Check light and dark, a small screen, 200% text size, rotation, system insets and the back gesture.
- Touch targets at least 48dp, text contrast at least 4.5:1, meaningful TalkBack labels, a logical focus order.
- Look at the drawn screens in `app/build/screens` and compare them with neighbouring ones. They draw light, dark and small; they do not yet draw 200% text.
