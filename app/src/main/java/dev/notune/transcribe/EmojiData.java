package dev.notune.transcribe;

/**
 * The emoji of both keyboards' emoji layouts, by category, each with a tab
 * icon and a name for screen readers. About 400 everyday emoji; a few of
 * the newest (🤌, 🩺, the coloured circles) may show as boxes on phones
 * older than Android 10 or 11.
 */
final class EmojiData {

    /** The tab of each category. */
    static final String[] ICONS = {"😀", "👋", "❤️", "🐶", "🍕", "⚽", "💡", "✅"};

    /** Each category's name, for screen readers. */
    static final int[] NAMES = {
            R.string.emoji_cat_smileys, R.string.emoji_cat_people, R.string.emoji_cat_hearts,
            R.string.emoji_cat_nature, R.string.emoji_cat_food, R.string.emoji_cat_activities,
            R.string.emoji_cat_objects, R.string.emoji_cat_symbols,
    };

    static final String[][] EMOJI = {
            ("😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 😋 😛 😜 🤪 😝 🤗 "
                    + "🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤧 🥵 🥶 "
                    + "😵 🤯 🥳 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 "
                    + "😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 💀 🤡 👻 👽 🤖 💩").split(" "),
            ("👋 🤚 ✋ 🖐️ 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 👐 "
                    + "🤲 🤝 🙏 💪 👀 👶 🧒 👦 👧 🧑 👨 👩 🧓 👴 👵 👨‍👩‍👧 👪 🤷 🤦 🙋 🙇 💃 🕺 "
                    + "🚶 🏃").split(" "),
            ("❤️ 🧡 💛 💚 💙 💜 🤎 🖤 🤍 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 💋 😻 🌹 💐 🥀 ✨ 💫 "
                    + "⭐ 🌟").split(" "),
            ("🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🐤 🦆 🦉 🐴 🦄 🐝 🦋 🐌 "
                    + "🐞 🐢 🐍 🐟 🐬 🐳 🌸 🌼 🌻 🌺 🌷 🌱 🌳 🌲 🍀 🍁 🍂 ☀️ 🌤️ ⛅ 🌧️ ⛈️ ❄️ ☃️ "
                    + "🌈 🌙 ⚡ 🔥 🌊").split(" "),
            ("🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🥕 🌽 🥔 🥐 🥖 🧀 🥚 🍳 🥞 "
                    + "🥓 🍗 🍔 🍟 🍕 🌭 🥪 🌮 🍝 🍜 🍲 🍣 🍰 🎂 🧁 🍪 🍫 🍬 🍦 ☕ 🍵 🍷 🍺 🍻 "
                    + "🥂 🍾").split(" "),
            ("⚽ 🏀 🏈 ⚾ 🎾 🏐 🏉 🎱 🏓 ⛳ 🚴 🏊 🎯 🎮 🎲 🎸 🎹 🎤 🎧 🎬 🎨 🎉 🎊 🎈 🎁 🎄 "
                    + "🎃 🏆 🥇 🚗 🚕 🚌 🚲 🛵 🚆 ✈️ 🚀 ⛵ 🚢 🏠 🏡 🏥 🏫 🏖️ ⛰️ 🗼 🏰 🌍").split(" "),
            ("📱 💻 ⌚ 📷 📞 📺 💡 🔦 🔋 🔌 💰 💳 ✉️ 📦 📅 📌 📎 ✏️ 📝 📚 📖 🔑 🔒 🔨 🧰 💊 "
                    + "🩺 🧸 🛒 🛏️ 🚿 🧴 👓 👕 👗 👟 👜 🎒 ☂️ ⏰ ⌛ 🕯️").split(" "),
            ("✅ ❌ ❓ ❗ ‼️ ⁉️ 💯 🆗 🆕 🆘 ⛔ 🚫 ⚠️ ♻️ ➡️ ⬅️ ⬆️ ⬇️ ↩️ 🔄 ➕ ➖ ✖️ ➗ 💲 ©️ "
                    + "®️ ™️ 🔴 🟠 🟡 🟢 🔵 🟣 ⚫ ⚪ 🔺 🔻 🎵 💤 💬 🕐").split(" "),
    };

    private EmojiData() {}
}
