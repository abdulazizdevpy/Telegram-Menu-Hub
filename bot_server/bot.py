import sys
import os
import json
import time
import uuid
import asyncio
import threading
import copy
import logging
from datetime import datetime
from typing import Dict

sys.dont_write_bytecode = True
os.environ["PYTHONDONTWRITEBYTECODE"] = "1"

try:
    from dotenv import load_dotenv
    load_dotenv()
except ImportError:
    pass

# ============ Firebase Admin SDK ============
import firebase_admin
from firebase_admin import credentials, firestore

FIREBASE_KEY_PATH = os.getenv("FIREBASE_KEY_PATH", "firebase_key.json")
FIREBASE_KEY_JSON = os.getenv("FIREBASE_KEY_JSON", "").strip()
FIRESTORE_DATABASE_ID = os.getenv(
    "FIRESTORE_DATABASE_ID",
    "ai-studio-android-telegram-1109e378-51a9-4809-a291-7390e7ec5e3f",
).strip()

if not firebase_admin._apps:
    if FIREBASE_KEY_JSON:
        cred = credentials.Certificate(json.loads(FIREBASE_KEY_JSON))
    else:
        if not os.path.exists(FIREBASE_KEY_PATH):
            raise FileNotFoundError(
                f"Firebase service account key not found at '{FIREBASE_KEY_PATH}'. "
                "Place firebase_key.json next to bot.py or set FIREBASE_KEY_JSON."
            )
        cred = credentials.Certificate(FIREBASE_KEY_PATH)
    firebase_admin.initialize_app(cred)

if FIRESTORE_DATABASE_ID and FIRESTORE_DATABASE_ID != "(default)":
    db = firestore.client(database_id=FIRESTORE_DATABASE_ID)
else:
    db = firestore.client()
# ============================================

from telegram import (
    InlineKeyboardButton,
    InlineKeyboardMarkup,
    ReplyKeyboardMarkup,
    KeyboardButton,
)
from telegram.ext import (
    ApplicationBuilder,
    CommandHandler,
    CallbackQueryHandler,
    MessageHandler,
    filters,
)
from telegram.error import BadRequest
from telegram.request import HTTPXRequest

TOKEN = os.getenv("BOT_TOKEN", "").strip()
if not TOKEN:
    raise RuntimeError("Missing BOT_TOKEN environment variable. Set BOT_TOKEN in .env or server environment.")

PRIMARY_ADMIN = int(os.getenv("PRIMARY_ADMIN", "8762461182").strip() or "8762461182")
BOT_STATES = {"active": "Active", "stopped": "Stopped"}

logging.basicConfig(
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s",
    level=logging.INFO,
)
logger = logging.getLogger(__name__)


class UserState:
    def __init__(self, user_id):
        self.user_id = user_id
        self.button_editor_active = False
        self.post_editor_active = False
        self.current_button_path = []
        self.selected_button_path = None
        self.post_editor_selected_button = None
        self.current_action = None
        self.temp_data = {}
        self.editing_post = None
        self.clipboard = {
            "button_data": None,
            "action": None,
            "source_path": None,
            "source_name": None,
            "used": False,
            "waiting_for_paste": False,
        }


class BotManager:
    def __init__(self):
        self._save_lock = threading.Lock()
        self._user_states_lock = threading.Lock()
        self.dirty = False
        self._autosave_task = None
        self.user_states: Dict[int, UserState] = {}
        self.load_data()
        self._start_autosave()

    def _start_autosave(self):
        def autosave_loop():
            while True:
                time.sleep(10)
                if self.dirty:
                    self.flush()

        self._autosave_task = threading.Thread(target=autosave_loop, daemon=True)
        self._autosave_task.start()

    def mark_dirty(self):
        self.dirty = True

    def get_user_state(self, user_id: int) -> UserState:
        with self._user_states_lock:
            if user_id not in self.user_states:
                self.user_states[user_id] = UserState(user_id)
            return self.user_states[user_id]

    def load_data(self):
        try:
            doc_ref = db.collection("bot").document("data")
            doc = doc_ref.get()

            if doc.exists:
                self.data = doc.to_dict()
                defaults = self.get_default_data()
                for key, value in defaults.items():
                    if key not in self.data:
                        self.data[key] = value
                logger.info("Data loaded from Firestore")
            else:
                self.data = self.get_default_data()
                self.dirty = True
                self.flush()
                logger.info("Created new bot data in Firestore")

        except Exception as e:
            logger.exception(f"Error loading data from Firestore: {e}")
            self.data = self.get_default_data()

    def get_default_data(self):
        return {
            "bot_state": "active",
            "main_posts": [],
            "buttons": [],
            "buttons_layout": {},
            "buttons_layout_user": {},
        }

    def save_data(self):
        self.dirty = True

    def flush(self):
        with self._save_lock:
            if not self.dirty:
                return
            try:
                doc_ref = db.collection("bot").document("data")
                # Only merge bot menu fields so externally published `app_update` metadata
                # (e.g. from GitHub Actions auto-release) is never overwritten by menu edits.
                menu_keys = (
                    "bot_state",
                    "main_posts",
                    "buttons",
                    "buttons_layout",
                    "buttons_layout_user",
                )
                payload = {k: self.data[k] for k in menu_keys if k in self.data}
                doc_ref.set(payload, merge=True)
                self.dirty = False
                logger.info("Data saved to Firestore (merge-safe)")
            except Exception as e:
                logger.error(f"Error flushing data to Firestore: {e}")

    def publish_app_update(
        self,
        version_code: int,
        download_url: str,
        release_notes: str = "",
        version_name: str = "",
        signing_sha256: str = "",
        release_tag: str = "",
    ):
        release_num = int(version_code)
        title = version_name.strip() if version_name and version_name.strip() else f"Update {release_num}"
        tag = release_tag.strip() if release_tag and release_tag.strip() else f"v{release_num}"
        notes = release_notes.strip() if release_notes and release_notes.strip() else f"Application Update {release_num}"
        now_iso = datetime.utcnow().isoformat() + "Z"
        now_ms = int(time.time() * 1000)
        payload = {
            "release_number": release_num,
            "release_tag": tag,
            "release_title": title,
            "latest_version_code": release_num,
            "latest_version_name": title,
            "download_url": download_url.strip(),
            "release_notes": notes,
            "published_at": now_iso,
            "published_at_ms": now_ms,
            "updated_at": now_iso,
        }
        if signing_sha256 and signing_sha256.strip():
            payload["signing_sha256"] = signing_sha256.strip().upper()
        with self._save_lock:
            doc_ref = db.collection("bot").document("data")
            doc_ref.set({"app_update": payload}, merge=True)
            self.data["app_update"] = payload
        logger.info(f"Published app_update {tag} ({title}) to Firestore")
        return payload

    def clear_app_update(self):
        with self._save_lock:
            doc_ref = db.collection("bot").document("data")
            doc_ref.set({"app_update": firestore.DELETE_FIELD}, merge=True)
            self.data.pop("app_update", None)
        logger.info("Cleared app_update from Firestore")

    def get_live_app_update(self):
        try:
            doc = db.collection("bot").document("data").get()
            if doc.exists:
                live_update = (doc.to_dict() or {}).get("app_update")
                if live_update is not None:
                    self.data["app_update"] = live_update
                else:
                    self.data.pop("app_update", None)
                return live_update
        except Exception as e:
            logger.error(f"Error fetching live app_update: {e}")
        return self.data.get("app_update")

    def is_admin(self, user_id):
        return PRIMARY_ADMIN != 0 and user_id == PRIMARY_ADMIN

    def get_bot_status(self):
        return BOT_STATES.get(self.data["bot_state"], "Active")

    def set_bot_state(self, state):
        if state in BOT_STATES:
            self.data["bot_state"] = state
            self.mark_dirty()

    def get_current_buttons(self, user_id=None, for_user=False):
        if user_id:
            state = self.get_user_state(user_id)
            path = state.current_button_path
        else:
            path = []
        buttons = self.data["buttons"]
        for index in path:
            if index < len(buttons) and "sub_buttons" in buttons[index]:
                buttons = buttons[index]["sub_buttons"]
            else:
                break
        if for_user:
            buttons = [btn for btn in buttons if not btn.get("hidden", False)]
        return buttons

    def get_button_by_path(self, path):
        if not path:
            return None
        buttons = self.data["buttons"]
        for i, index in enumerate(path):
            if index < len(buttons):
                if i == len(path) - 1:
                    return buttons[index]
                if "sub_buttons" in buttons[index]:
                    buttons = buttons[index]["sub_buttons"]
                else:
                    return None
            else:
                return None
        return None

    def get_buttons_by_path(self, path):
        buttons = self.data["buttons"]
        for index in path:
            if index < len(buttons) and "sub_buttons" in buttons[index]:
                buttons = buttons[index]["sub_buttons"]
            else:
                return []
        return buttons

    def delete_button_by_path(self, path):
        if not path:
            return False
        parent_path = path[:-1]
        deleted_index = path[-1]
        if len(path) == 1:
            if path[0] < len(self.data["buttons"]):
                del self.data["buttons"][path[0]]
                self.update_layout_after_deletion(parent_path, deleted_index)
                self.mark_dirty()
                return True
        else:
            parent_buttons = self.data["buttons"]
            for index in parent_path:
                if index < len(parent_buttons) and "sub_buttons" in parent_buttons[index]:
                    parent_buttons = parent_buttons[index]["sub_buttons"]
                else:
                    return False
            if path[-1] < len(parent_buttons):
                del parent_buttons[path[-1]]
                self.update_layout_after_deletion(parent_path, deleted_index)
                self.mark_dirty()
                return True
        return False

    def update_layout_after_deletion(self, parent_path, deleted_index):
        path_key = str(parent_path)
        current_layout = self.data.get("buttons_layout", {}).get(path_key, [])
        buttons = self.get_buttons_by_path(parent_path)
        total_remaining = len(buttons)
        if total_remaining == 0:
            if path_key in self.data.get("buttons_layout", {}):
                del self.data["buttons_layout"][path_key]
            return
        all_buttons = []
        button_index = 0
        for row_size in current_layout:
            row_buttons = []
            for _ in range(row_size):
                if button_index < total_remaining + 1:
                    row_buttons.append(button_index)
                    button_index += 1
            if row_buttons:
                all_buttons.append(row_buttons)
        deleted_row = -1
        deleted_pos = -1
        for i, row in enumerate(all_buttons):
            if deleted_index in row:
                deleted_row = i
                deleted_pos = row.index(deleted_index)
                break
        if deleted_row != -1:
            all_buttons[deleted_row].pop(deleted_pos)
            if not all_buttons[deleted_row]:
                all_buttons.pop(deleted_row)
        new_layout = [len(row) for row in all_buttons if len(row) > 0]
        if not new_layout:
            if path_key in self.data.get("buttons_layout", {}):
                del self.data["buttons_layout"][path_key]
        else:
            self.data["buttons_layout"][path_key] = new_layout

    def get_layout_for_current_path(self, user_id=None, for_user=False):
        if user_id:
            state = self.get_user_state(user_id)
            path_key = str(state.current_button_path)
        else:
            path_key = str([])
        if for_user:
            return self.data.get("buttons_layout_user", {}).get(path_key, [])
        return self.data.get("buttons_layout", {}).get(path_key, [])

    def save_layout_for_current_path(self, layout, user_id=None, for_user=False):
        if user_id:
            state = self.get_user_state(user_id)
            path_key = str(state.current_button_path)
        else:
            path_key = str([])
        if "buttons_layout" not in self.data:
            self.data["buttons_layout"] = {}
        if "buttons_layout_user" not in self.data:
            self.data["buttons_layout_user"] = {}
        if for_user:
            self.data["buttons_layout_user"][path_key] = layout
        else:
            self.data["buttons_layout"][path_key] = layout
        self.mark_dirty()

    def get_buttons_grouped_by_layout(self, user_id=None, for_user=False):
        buttons = self.get_current_buttons(user_id=user_id, for_user=for_user)
        layout = self.get_layout_for_current_path(user_id=user_id, for_user=for_user)
        if not layout or not buttons:
            return [[btn] for btn in buttons]
        result = []
        button_index = 0
        for row_count in layout:
            row = []
            for _ in range(row_count):
                if button_index < len(buttons):
                    row.append(buttons[button_index])
                    button_index += 1
            if row:
                result.append(row)
        while button_index < len(buttons):
            result.append([buttons[button_index]])
            button_index += 1
        return result

    def find_and_delete_post(self, post_to_delete):
        for i, post in enumerate(self.data["main_posts"]):
            if post.get("timestamp") == post_to_delete.get("timestamp"):
                del self.data["main_posts"][i]
                return True
        return self._search_posts_in_buttons(self.data["buttons"], post_to_delete)

    def _search_posts_in_buttons(self, buttons, post_to_delete):
        for button in buttons:
            if "posts" in button:
                for i, post in enumerate(button["posts"]):
                    if post.get("timestamp") == post_to_delete.get("timestamp"):
                        del button["posts"][i]
                        return True
            if "sub_buttons" in button:
                if self._search_posts_in_buttons(button["sub_buttons"], post_to_delete):
                    return True
        return False

    def find_and_update_post(self, old_post, new_post_data):
        for i, post in enumerate(self.data["main_posts"]):
            if post.get("timestamp") == old_post.get("timestamp"):
                self.data["main_posts"][i] = new_post_data
                return True
        return self._search_and_update_posts_in_buttons(self.data["buttons"], old_post, new_post_data)

    def _search_and_update_posts_in_buttons(self, buttons, old_post, new_post_data):
        for button in buttons:
            if "posts" in button:
                for i, post in enumerate(button["posts"]):
                    if post.get("timestamp") == old_post.get("timestamp"):
                        button["posts"][i] = new_post_data
                        return True
            if "sub_buttons" in button:
                if self._search_and_update_posts_in_buttons(button["sub_buttons"], old_post, new_post_data):
                    return True
        return False


bot_manager = BotManager()
active_send_tasks = {}


def stop_user_sending(user_id):
    if user_id in active_send_tasks:
        del active_send_tasks[user_id]


def get_path_display(user_id=None):
    try:
        if user_id:
            state = bot_manager.get_user_state(user_id)
            current_path = state.current_button_path
        else:
            current_path = []
        path_parts = ["Main Menu"]
        buttons = bot_manager.data["buttons"]
        for index in current_path:
            if index < len(buttons):
                path_parts.append(buttons[index]["name"])
                if "sub_buttons" in buttons[index]:
                    buttons = buttons[index]["sub_buttons"]
        path_display = " → ".join(path_parts)
        if user_id:
            state = bot_manager.get_user_state(user_id)
            post_editor_selected = state.post_editor_selected_button
            if post_editor_selected and len(post_editor_selected) > len(current_path):
                selected_button = bot_manager.get_button_by_path(post_editor_selected)
                if selected_button:
                    path_display += f" → ({selected_button['name']})"
        return f"📂 {path_display}"
    except Exception as e:
        logger.error(f"Error getting path display: {e}")
        return "📂 Main Menu"


async def delete_message_after_delay(context, chat_id, message_id, delay=2):
    try:
        await asyncio.sleep(delay)
        try:
            await context.bot.delete_message(chat_id=chat_id, message_id=message_id)
        except Exception:
            pass
    except asyncio.CancelledError:
        pass
    except Exception:
        pass


async def delete_management_messages(context, chat_id, message_ids):
    for msg_id in message_ids:
        try:
            await context.bot.delete_message(chat_id=chat_id, message_id=msg_id)
        except Exception:
            pass


def track_management_message(context, message_id):
    if "management_messages" not in context.user_data:
        context.user_data["management_messages"] = []
    context.user_data["management_messages"].append(message_id)


async def create_post_data_with_any_file(message):
    try:
        post_data = {"type": "text", "content": "", "timestamp": datetime.now().isoformat()}
        if message.text:
            post_data["content"] = message.text
            post_data["type"] = "text"
            return post_data
        elif message.photo:
            post_data["type"] = "photo"
            post_data["file_id"] = message.photo[-1].file_id
            post_data["caption"] = message.caption or ""
            return post_data
        elif message.video:
            vid = message.video
            post_data["type"] = "video"
            post_data["file_id"] = vid.file_id
            post_data["caption"] = message.caption or ""
            post_data["file_name"] = vid.file_name
            post_data["file_size"] = vid.file_size
            post_data["duration"] = vid.duration
            post_data["mime_type"] = vid.mime_type
            if vid.thumbnail:
                post_data["thumbnail_file_id"] = vid.thumbnail.file_id
            return post_data
        elif message.document:
            file = message.document
            file_name = file.file_name or "file"
            post_data["type"] = "document"
            post_data["file_id"] = file.file_id
            post_data["caption"] = message.caption or ""
            post_data["file_name"] = file_name
            post_data["mime_type"] = file.mime_type
            post_data["file_size"] = file.file_size
            return post_data
        elif message.audio:
            post_data["type"] = "audio"
            post_data["file_id"] = message.audio.file_id
            post_data["caption"] = message.caption or ""
            post_data["performer"] = message.audio.performer
            post_data["title"] = message.audio.title
            post_data["duration"] = message.audio.duration
            post_data["file_name"] = message.audio.file_name
            post_data["file_size"] = message.audio.file_size
            post_data["mime_type"] = message.audio.mime_type
            return post_data
        elif message.voice:
            post_data["type"] = "voice"
            post_data["file_id"] = message.voice.file_id
            post_data["caption"] = message.caption or ""
            post_data["duration"] = message.voice.duration
            post_data["file_size"] = message.voice.file_size
            post_data["mime_type"] = message.voice.mime_type
            return post_data
        elif message.sticker:
            post_data["type"] = "sticker"
            post_data["file_id"] = message.sticker.file_id
            post_data["emoji"] = message.sticker.emoji
            return post_data
        elif message.animation:
            post_data["type"] = "animation"
            post_data["file_id"] = message.animation.file_id
            post_data["caption"] = message.caption or ""
            return post_data
    except Exception as e:
        logger.error(f"Error creating post data with file: {e}")
    return None


async def _send_with_markdown_fallback(send_fn, **kwargs):
    """Sends a Telegram message/media with Markdown, falling back to plain text if entity parsing fails."""
    if "caption" in kwargs:
        raw_caption = kwargs.get("caption")
        if isinstance(raw_caption, str) and raw_caption.strip():
            safe_caption = raw_caption[:1021] + "..." if len(raw_caption) > 1024 else raw_caption
            kwargs["caption"] = safe_caption
            kwargs["parse_mode"] = "Markdown"
        else:
            kwargs["caption"] = None
            kwargs.pop("parse_mode", None)
    elif kwargs.get("parse_mode") is None and "text" in kwargs:
        kwargs["parse_mode"] = "Markdown"

    try:
        return await send_fn(**kwargs)
    except BadRequest as e:
        if kwargs.get("parse_mode") is not None:
            logger.warning(f"Markdown parse_mode failed ({e}); retrying as plain text.")
            retry_kwargs = dict(kwargs)
            retry_kwargs.pop("parse_mode", None)
            return await send_fn(**retry_kwargs)
        raise


async def send_post(update, context, post, show_management=False, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        post_type = post.get("type", "text")
        message = None

        if post_type == "text":
            content = post.get("content") or ""
            if not content:
                return None
            message = await _send_with_markdown_fallback(
                update.message.reply_text,
                text=content,
                parse_mode="Markdown",
            )
        elif post_type == "photo":
            caption = post.get("caption") or ""
            message = await _send_with_markdown_fallback(
                update.message.reply_photo,
                photo=post.get("file_id"),
                caption=caption,
            )
        elif post_type == "video":
            caption = post.get("caption") or ""
            message = await _send_with_markdown_fallback(
                update.message.reply_video,
                video=post.get("file_id"),
                caption=caption,
            )
        elif post_type == "document":
            caption = post.get("caption") or ""
            file_name = post.get("file_name") or "document"
            message = await _send_with_markdown_fallback(
                update.message.reply_document,
                document=post.get("file_id"),
                caption=caption,
                filename=file_name,
            )
        elif post_type == "audio":
            caption = post.get("caption") or ""
            audio_kwargs = {
                "audio": post.get("file_id"),
                "caption": caption,
            }
            if post.get("performer"):
                audio_kwargs["performer"] = post.get("performer")
            if post.get("title"):
                audio_kwargs["title"] = post.get("title")
            message = await _send_with_markdown_fallback(
                update.message.reply_audio,
                **audio_kwargs,
            )
        elif post_type == "voice":
            caption = post.get("caption") or ""
            message = await _send_with_markdown_fallback(
                update.message.reply_voice,
                voice=post.get("file_id"),
                caption=caption,
            )
        elif post_type == "sticker":
            message = await update.message.reply_sticker(sticker=post.get("file_id"))
        elif post_type == "animation":
            caption = post.get("caption") or ""
            message = await _send_with_markdown_fallback(
                update.message.reply_animation,
                animation=post.get("file_id"),
                caption=caption,
            )

        if message:
            context.user_data["last_post_message_id"] = message.message_id

        if show_management and bot_manager.is_admin(user_id) and message:
            reply_markup = build_post_management_keyboard(post, message.message_id)
            try:
                await message.edit_reply_markup(reply_markup=reply_markup)
                context.user_data[f"post_{message.message_id}"] = post
                track_management_message(context, message.message_id)
            except Exception:
                await show_post_management(update, context, post, message.message_id, user_id=user_id)

        return message
    except Exception as e:
        logger.exception(f"Error sending post: {e}")
        return None


def build_post_management_keyboard(post, message_id):
    keyboard = [[
        InlineKeyboardButton("📝 Edit", callback_data=f"edit_post_{message_id}"),
        InlineKeyboardButton("🗑 Delete", callback_data=f"delete_post_{message_id}"),
    ]]
    if post.get("type") == "audio":
        title_label = "🏷️ عنوان التطبيق ✅" if post.get("app_title") else "🏷️ إضافة عنوان (للتطبيق)"
        performer_label = "🎙️ مؤدي التطبيق ✅" if post.get("app_performer") else "🎙️ إضافة مؤدي (للتطبيق)"
        keyboard.append([
            InlineKeyboardButton(title_label, callback_data=f"app_title_{message_id}"),
            InlineKeyboardButton(performer_label, callback_data=f"app_performer_{message_id}"),
        ])
    return InlineKeyboardMarkup(keyboard)


async def show_post_management(update, context, post, message_id, user_id=None):
    try:
        reply_markup = build_post_management_keyboard(post, message_id)
        context.user_data[f"post_{message_id}"] = post
        msg = await update.message.reply_text("🛠 Manage", reply_markup=reply_markup)
        track_management_message(context, msg.message_id)
    except Exception as e:
        logger.error(f"Error showing post management: {e}")


async def send_posts_background(update, context, posts, user_id, task_id, control_msg_id, chat_id, show_management=False):
    try:
        total = len(posts)
        sent = 0
        success_count = 0
        failed_count = 0

        for post in posts:
            if user_id not in active_send_tasks or active_send_tasks.get(user_id) != task_id:
                try:
                    await context.bot.edit_message_text(
                        chat_id=chat_id,
                        message_id=control_msg_id,
                        text="⏹️ Stopped",
                    )
                    asyncio.create_task(delete_message_after_delay(context, chat_id, control_msg_id, 2))
                except Exception:
                    pass
                return

            try:
                sent_msg = await send_post(update, context, post, show_management=show_management, user_id=user_id)
                if sent_msg is not None:
                    success_count += 1
                else:
                    failed_count += 1
            except Exception as e:
                logger.error(f"Failed to send post: {e}")
                failed_count += 1

            sent += 1
            await asyncio.sleep(0.05)

            if sent % 5 == 0 or sent == total:
                if user_id in active_send_tasks and active_send_tasks.get(user_id) == task_id:
                    try:
                        new_keyboard = InlineKeyboardMarkup([[
                            InlineKeyboardButton("⏹️ Stop", callback_data=f"stop_send_{task_id}")
                        ]])
                        await context.bot.edit_message_text(
                            chat_id=chat_id,
                            message_id=control_msg_id,
                            text=f"📥 Sending {sent}/{total}",
                            reply_markup=new_keyboard,
                        )
                    except Exception:
                        pass

        if user_id in active_send_tasks and active_send_tasks.get(user_id) == task_id:
            if success_count == total and failed_count == 0:
                await context.bot.edit_message_text(
                    chat_id=chat_id,
                    message_id=control_msg_id,
                    text="✅ Completed",
                )
            else:
                await context.bot.edit_message_text(
                    chat_id=chat_id,
                    message_id=control_msg_id,
                    text=f"✅ Completed\n✅ Success → {success_count}\n❌ Failed → {failed_count}",
                )
            asyncio.create_task(delete_message_after_delay(context, chat_id, control_msg_id, 2))
            del active_send_tasks[user_id]

    except Exception as e:
        logger.exception(f"Error in send_posts_background: {e}")
        if user_id in active_send_tasks and active_send_tasks.get(user_id) == task_id:
            try:
                await context.bot.edit_message_text(
                    chat_id=chat_id,
                    message_id=control_msg_id,
                    text="❌ Failed",
                )
                asyncio.create_task(delete_message_after_delay(context, chat_id, control_msg_id, 2))
            except Exception:
                pass
            del active_send_tasks[user_id]


async def send_posts_with_progress(update, context, posts, user_id=None, show_management=False):
    if user_id is None:
        user_id = update.effective_user.id

    total = len(posts)

    if user_id in active_send_tasks:
        del active_send_tasks[user_id]
        await asyncio.sleep(0.1)

    task_id = str(uuid.uuid4())
    active_send_tasks[user_id] = task_id

    if total > 5:
        keyboard = InlineKeyboardMarkup([[
            InlineKeyboardButton("⏹️ Stop", callback_data=f"stop_send_{task_id}")
        ]])
        control_msg = await update.message.reply_text(
            f"📥 Sending 0/{total}",
            reply_markup=keyboard,
        )
        chat_id = update.effective_chat.id
        asyncio.create_task(send_posts_background(
            update, context, posts, user_id, task_id,
            control_msg.message_id, chat_id, show_management,
        ))
    else:
        for post in posts:
            if user_id not in active_send_tasks or active_send_tasks.get(user_id) != task_id:
                return
            try:
                await send_post(update, context, post, show_management=show_management, user_id=user_id)
            except Exception as e:
                logger.error(f"Failed to send post: {e}")
            await asyncio.sleep(0.05)

        if user_id in active_send_tasks and active_send_tasks.get(user_id) == task_id:
            del active_send_tasks[user_id]


async def cancel_sending(update, context, user_id, task_id):
    query = update.callback_query
    await query.answer("⏹️ Stopping...")

    if user_id in active_send_tasks and active_send_tasks.get(user_id) == task_id:
        del active_send_tasks[user_id]
        try:
            await query.edit_message_text("⏹️ Stopped")
            asyncio.create_task(delete_message_after_delay(
                context, query.message.chat_id, query.message.message_id, 2
            ))
        except Exception as e:
            logger.error(f"Error cancelling send: {e}")
    else:
        await query.answer("No active task", show_alert=True)


async def send_current_posts(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        state = bot_manager.get_user_state(user_id)
        current_path = state.current_button_path

        if not current_path:
            posts = bot_manager.data["main_posts"]
            show_mgmt = bot_manager.is_admin(user_id) and state.post_editor_active
            if posts:
                if len(posts) > 5:
                    await send_posts_with_progress(update, context, posts, user_id=user_id, show_management=show_mgmt)
                else:
                    for post in posts:
                        if user_id in active_send_tasks:
                            break
                        await send_post(update, context, post, show_management=show_mgmt, user_id=user_id)
                        await asyncio.sleep(0.05)
        else:
            current_button = bot_manager.get_button_by_path(current_path)
            if current_button and current_button.get("posts"):
                posts = current_button["posts"]
                show_mgmt = bot_manager.is_admin(user_id) and state.post_editor_active
                if len(posts) > 5:
                    await send_posts_with_progress(update, context, posts, user_id=user_id, show_management=show_mgmt)
                else:
                    for post in posts:
                        if user_id in active_send_tasks:
                            break
                        await send_post(update, context, post, show_management=show_mgmt, user_id=user_id)
                        await asyncio.sleep(0.05)
    except Exception as e:
        logger.error(f"Error sending current posts: {e}")


async def send_temp_message(update, context, text, **kwargs):
    try:
        if update.message:
            return await update.message.reply_text(text, **kwargs)
        elif update.callback_query and update.callback_query.message:
            return await update.callback_query.message.reply_text(text, **kwargs)
    except Exception as e:
        logger.exception(f"Error in send_temp_message: {e}")
    return None


async def rebuild_user_layout(user_id, context):
    state = bot_manager.get_user_state(user_id)
    current_path = state.current_button_path
    path_key = str(current_path)

    all_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False)
    visible_buttons = [btn for btn in all_buttons if not btn.get("hidden", False)]
    admin_layout = bot_manager.get_layout_for_current_path(user_id=user_id, for_user=False)

    new_user_layout = []
    if admin_layout and all_buttons:
        button_index = 0
        remaining_visible = len(visible_buttons)
        for row_size in admin_layout:
            if remaining_visible <= 0:
                break
            visible_in_row = 0
            for _ in range(row_size):
                if button_index < len(all_buttons):
                    if not all_buttons[button_index].get("hidden", False):
                        visible_in_row += 1
                        remaining_visible -= 1
                    button_index += 1
            if visible_in_row > 0:
                new_user_layout.append(visible_in_row)
        while button_index < len(all_buttons) and remaining_visible > 0:
            if not all_buttons[button_index].get("hidden", False):
                new_user_layout.append(1)
                remaining_visible -= 1
            button_index += 1

    if not new_user_layout and visible_buttons:
        new_user_layout = [1] * len(visible_buttons)

    if "buttons_layout_user" not in bot_manager.data:
        bot_manager.data["buttons_layout_user"] = {}
    bot_manager.data["buttons_layout_user"][path_key] = new_user_layout
    bot_manager.mark_dirty()
    return new_user_layout


async def send_main_keyboard(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)

    if state.button_editor_active and bot_manager.is_admin(user_id):
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    if state.post_editor_active and bot_manager.is_admin(user_id):
        await send_post_editor_keyboard(update, context, user_id=user_id)
        return

    current_path = state.current_button_path
    grouped_buttons = bot_manager.get_buttons_grouped_by_layout(user_id=user_id, for_user=False)
    keyboard = []
    for row in grouped_buttons:
        row_buttons = []
        for button in row:
            if button is None:
                continue
            button_name = button["name"]
            if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
                button_name = f"📁 {button_name}"
            if button.get("hidden", False):
                button_name = f"👻 {button_name}"
            row_buttons.append(KeyboardButton(button_name))
        if row_buttons:
            keyboard.append(row_buttons)

    if current_path:
        keyboard.append([KeyboardButton("🔙 Back"), KeyboardButton("📂 Main Menu")])
    elif not keyboard:
        keyboard.append([KeyboardButton("📂 Main Menu")])

    if bot_manager.is_admin(user_id):
        keyboard.append([KeyboardButton("📝 Content Editor"), KeyboardButton("🎛 Button Editor")])

    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    menu_text = "📂 Menu" if current_path else "📂 Main Menu"
    await update.message.reply_text(menu_text, reply_markup=reply_markup)


async def send_normal_user_keyboard(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    current_path = state.current_button_path
    path_key = str(current_path)

    all_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False)
    if bot_manager.is_admin(user_id):
        visible_buttons = all_buttons
    else:
        visible_buttons = [btn for btn in all_buttons if not btn.get("hidden", False)]

    if "buttons_layout_user" not in bot_manager.data:
        bot_manager.data["buttons_layout_user"] = {}

    admin_layout = bot_manager.get_layout_for_current_path(user_id=user_id, for_user=False)
    new_user_layout = []

    if admin_layout and all_buttons:
        button_index = 0
        for row_size in admin_layout:
            visible_in_row = 0
            for _ in range(row_size):
                if button_index < len(all_buttons):
                    if bot_manager.is_admin(user_id) or not all_buttons[button_index].get("hidden", False):
                        visible_in_row += 1
                    button_index += 1
            if visible_in_row > 0:
                new_user_layout.append(visible_in_row)
        while button_index < len(all_buttons):
            if bot_manager.is_admin(user_id) or not all_buttons[button_index].get("hidden", False):
                new_user_layout.append(1)
            button_index += 1
    else:
        visible_count = len(visible_buttons)
        new_user_layout = [1] * visible_count if visible_count > 0 else []

    bot_manager.data["buttons_layout_user"][path_key] = new_user_layout
    bot_manager.mark_dirty()

    keyboard = []
    button_index = 0
    for row_size in new_user_layout:
        row_buttons = []
        for _ in range(row_size):
            if button_index < len(visible_buttons):
                button = visible_buttons[button_index]
                button_name = button["name"]
                if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
                    button_name = f"📁 {button_name}"
                if button.get("hidden", False):
                    button_name = f"👻 {button_name}"
                row_buttons.append(KeyboardButton(button_name))
                button_index += 1
        if row_buttons:
            keyboard.append(row_buttons)

    if current_path:
        keyboard.append([KeyboardButton("🔙 Back"), KeyboardButton("📂 Main Menu")])
    elif not keyboard:
        keyboard.append([KeyboardButton("📂 Main Menu")])

    if bot_manager.is_admin(user_id) and not state.button_editor_active and not state.post_editor_active:
        keyboard.append([KeyboardButton("📝 Content Editor"), KeyboardButton("🎛 Button Editor")])

    if not keyboard:
        return

    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    menu_text = "📂 Menu" if current_path else "📂 Main Menu"
    await update.message.reply_text(menu_text, reply_markup=reply_markup)


async def send_button_editor_keyboard(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    try:
        current_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False) or []
        grouped_buttons = bot_manager.get_buttons_grouped_by_layout(user_id=user_id, for_user=False) or []

        keyboard = []
        for row in grouped_buttons:
            row_buttons = []
            for button in row:
                if button is None:
                    continue
                button_name = button.get("name", "Unknown")

                if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
                    button_name = f"📁 {button_name}"
                if button.get("hidden", False):
                    button_name = f"👻 {button_name}"

                for i, btn in enumerate(current_buttons):
                    if btn is None:
                        continue
                    if btn.get("name") == button.get("name"):
                        if (
                            state.selected_button_path
                            and len(state.selected_button_path) == len(state.current_button_path) + 1
                            and state.selected_button_path[-1] == i
                        ):
                            button_name = f"✅ {button_name}"
                        break
                row_buttons.append(KeyboardButton(button_name))
            if row_buttons:
                keyboard.append(row_buttons)

        if state.current_button_path:
            keyboard.append([KeyboardButton("🔙 Back"), KeyboardButton("📂 Main Menu")])

        clipboard = state.clipboard if hasattr(state, "clipboard") else None
        has_clipboard = clipboard and clipboard.get("waiting_for_paste") and clipboard.get("button_data") and not clipboard.get("used")

        if has_clipboard:
            keyboard.append([KeyboardButton("📌 Paste Button"), KeyboardButton("🚫 Cancel Clipboard")])
        elif state.selected_button_path and len(state.selected_button_path) == len(state.current_button_path) + 1:
            keyboard.append([KeyboardButton("🗑 Delete Button"), KeyboardButton("📝 Edit Button Name")])
            keyboard.append([KeyboardButton("👁️ Hide/Show"), KeyboardButton("➕ Add Internal Button")])
            keyboard.append([KeyboardButton("📋 Copy Button"), KeyboardButton("✂️ Cut Button")])
            keyboard.append([KeyboardButton("➕ Add Button"), KeyboardButton("🛑 Stop Button Editor")])
            keyboard.append([KeyboardButton("🔄 Arrange Buttons"), KeyboardButton("📝 Content Editor")])
        else:
            keyboard.append([KeyboardButton("➕ Add Button"), KeyboardButton("🔄 Arrange Buttons")])
            keyboard.append([KeyboardButton("🛑 Stop Button Editor"), KeyboardButton("📝 Content Editor")])

        reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
        path_display = get_path_display(user_id=user_id)
        if update.message:
            await update.message.reply_text(f"🎛 Button Editor\n{path_display}", reply_markup=reply_markup)
        elif update.callback_query and update.callback_query.message:
            await update.callback_query.message.reply_text(f"🎛 Button Editor\n{path_display}", reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error in send_button_editor_keyboard: {e}")


async def send_post_editor_keyboard(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    try:
        current_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False) or []
        grouped_buttons = bot_manager.get_buttons_grouped_by_layout(user_id=user_id, for_user=False) or []

        keyboard = []
        for row in grouped_buttons:
            row_buttons = []
            for button in row:
                if button is None:
                    continue
                button_name = button.get("name", "Unknown")

                if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
                    button_name = f"📁 {button_name}"
                if button.get("hidden", False):
                    button_name = f"👻 {button_name}"

                for i, btn in enumerate(current_buttons):
                    if btn is None:
                        continue
                    if btn.get("name") == button.get("name"):
                        if (
                            state.post_editor_selected_button
                            and len(state.post_editor_selected_button) == len(state.current_button_path) + 1
                            and state.post_editor_selected_button[-1] == i
                        ):
                            button_name = f"✅ {button_name}"
                        break
                row_buttons.append(KeyboardButton(button_name))
            if row_buttons:
                keyboard.append(row_buttons)

        if state.current_button_path:
            keyboard.append([KeyboardButton("🔙 Back"), KeyboardButton("📂 Main Menu")])

        keyboard.append([KeyboardButton("➕ Add Message")])
        keyboard.append([KeyboardButton("🎛 Button Editor"), KeyboardButton("🛑 Stop Content Editor")])

        reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
        path_display = get_path_display(user_id=user_id)
        if update.message:
            await update.message.reply_text(f"📝 Content Editor\n{path_display}", reply_markup=reply_markup)
        elif update.callback_query and update.callback_query.message:
            await update.callback_query.message.reply_text(f"📝 Content Editor\n{path_display}", reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error in send_post_editor_keyboard: {e}")


async def start_command(update, context):
    user_id = update.effective_user.id

    if bot_manager.is_admin(user_id):
        stop_user_sending(user_id)

        state = bot_manager.get_user_state(user_id)
        state.button_editor_active = False
        state.post_editor_active = False
        state.selected_button_path = None
        state.post_editor_selected_button = None
        state.current_action = None
        state.editing_post = None
        state.temp_data = {}
        state.current_button_path = []
        state.clipboard = {
            "button_data": None, "action": None, "source_path": None,
            "source_name": None, "used": False, "waiting_for_paste": False,
        }
        bot_manager.mark_dirty()

        await rebuild_user_layout(user_id, context)
        await send_current_posts(update, context, user_id=user_id)
        await send_main_keyboard(update, context, user_id=user_id)
        return

    state = bot_manager.get_user_state(user_id)
    state.current_button_path = []
    state.selected_button_path = None
    state.post_editor_selected_button = None
    state.current_action = None
    bot_manager.mark_dirty()

    await rebuild_user_layout(user_id, context)
    await send_current_posts(update, context, user_id=user_id)
    await send_normal_user_keyboard(update, context, user_id=user_id)


async def start_button_editor(update, context):
    user_id = update.effective_user.id
    if not bot_manager.is_admin(user_id):
        await send_temp_message(update, context, "⛔ Access denied")
        return

    stop_user_sending(user_id)
    chat_id = update.effective_chat.id
    management_ids = context.user_data.get("management_messages", [])
    if management_ids:
        await delete_management_messages(context, chat_id, management_ids)
    context.user_data["management_messages"] = []

    state = bot_manager.get_user_state(user_id)
    state.post_editor_active = False
    state.post_editor_selected_button = None
    state.button_editor_active = True
    state.selected_button_path = None
    state.current_action = None
    state.editing_post = None
    state.temp_data = {}
    state.clipboard = {
        "button_data": None, "action": None, "source_path": None,
        "source_name": None, "used": False, "waiting_for_paste": False,
    }
    bot_manager.mark_dirty()
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def start_post_editor(update, context):
    user_id = update.effective_user.id
    if not bot_manager.is_admin(user_id):
        await send_temp_message(update, context, "⛔ Access denied")
        return

    stop_user_sending(user_id)
    chat_id = update.effective_chat.id
    management_ids = context.user_data.get("management_messages", [])
    if management_ids:
        await delete_management_messages(context, chat_id, management_ids)
    context.user_data["management_messages"] = []

    state = bot_manager.get_user_state(user_id)
    state.button_editor_active = False
    state.selected_button_path = None
    state.post_editor_active = True
    state.post_editor_selected_button = None
    state.current_action = None
    state.editing_post = None
    state.temp_data = {}
    bot_manager.mark_dirty()
    await send_current_posts(update, context, user_id=user_id)
    await send_post_editor_keyboard(update, context, user_id=user_id)


async def stop_button_editor(update, context):
    user_id = update.effective_user.id
    if not bot_manager.is_admin(user_id):
        await send_temp_message(update, context, "⛔ Access denied")
        return

    stop_user_sending(user_id)
    chat_id = update.effective_chat.id
    management_ids = context.user_data.get("management_messages", [])
    if management_ids:
        await delete_management_messages(context, chat_id, management_ids)
    context.user_data["management_messages"] = []

    for k in [k for k in list(context.user_data.keys()) if k.startswith("post_")]:
        context.user_data.pop(k, None)

    state = bot_manager.get_user_state(user_id)
    state.button_editor_active = False
    state.selected_button_path = None
    state.current_action = None
    state.temp_data = {}
    state.clipboard = {
        "button_data": None, "action": None, "source_path": None,
        "source_name": None, "used": False, "waiting_for_paste": False,
    }
    bot_manager.flush()
    await send_current_posts(update, context, user_id=user_id)
    await send_main_keyboard(update, context, user_id=user_id)


async def stop_post_editor(update, context):
    user_id = update.effective_user.id
    if not bot_manager.is_admin(user_id):
        await send_temp_message(update, context, "⛔ Access denied")
        return

    stop_user_sending(user_id)
    chat_id = update.effective_chat.id
    management_ids = context.user_data.get("management_messages", [])
    if management_ids:
        await delete_management_messages(context, chat_id, management_ids)
    context.user_data["management_messages"] = []

    for k in [k for k in list(context.user_data.keys()) if k.startswith("post_")]:
        context.user_data.pop(k, None)

    state = bot_manager.get_user_state(user_id)
    state.post_editor_active = False
    state.post_editor_selected_button = None
    state.editing_post = None
    state.current_action = None
    state.temp_data = {}
    bot_manager.flush()
    await send_current_posts(update, context, user_id=user_id)
    await send_main_keyboard(update, context, user_id=user_id)


async def handle_back_navigation(update, context):
    user_id = update.effective_user.id
    is_admin = bot_manager.is_admin(user_id)

    if is_admin:
        stop_user_sending(user_id)
        chat_id = update.effective_chat.id
        management_ids = context.user_data.get("management_messages", [])
        if management_ids:
            await delete_management_messages(context, chat_id, management_ids)
        context.user_data["management_messages"] = []

    state = bot_manager.get_user_state(user_id)
    current_path = state.current_button_path
    state.selected_button_path = None
    state.post_editor_selected_button = None
    if current_path:
        state.current_button_path = current_path[:-1]
        bot_manager.mark_dirty()

    await rebuild_user_layout(user_id, context)
    await send_current_posts(update, context, user_id=user_id)

    if is_admin and state.button_editor_active:
        await send_button_editor_keyboard(update, context, user_id=user_id)
    elif is_admin and state.post_editor_active:
        await send_post_editor_keyboard(update, context, user_id=user_id)
    elif is_admin:
        await send_main_keyboard(update, context, user_id=user_id)
    else:
        await send_normal_user_keyboard(update, context, user_id=user_id)


async def handle_main_menu(update, context):
    user_id = update.effective_user.id
    is_admin = bot_manager.is_admin(user_id)

    if is_admin:
        stop_user_sending(user_id)
        chat_id = update.effective_chat.id
        management_ids = context.user_data.get("management_messages", [])
        if management_ids:
            await delete_management_messages(context, chat_id, management_ids)
        context.user_data["management_messages"] = []

    state = bot_manager.get_user_state(user_id)
    state.selected_button_path = None
    state.post_editor_selected_button = None
    state.current_button_path = []
    bot_manager.mark_dirty()

    await rebuild_user_layout(user_id, context)
    await send_current_posts(update, context, user_id=user_id)

    if is_admin and state.button_editor_active:
        await send_button_editor_keyboard(update, context, user_id=user_id)
    elif is_admin and state.post_editor_active:
        await send_post_editor_keyboard(update, context, user_id=user_id)
    elif is_admin:
        await send_main_keyboard(update, context, user_id=user_id)
    else:
        await send_normal_user_keyboard(update, context, user_id=user_id)


async def copy_button(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    button = bot_manager.get_button_by_path(selected_path)
    if not button:
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    state.clipboard = {
        "button_data": copy.deepcopy(button),
        "action": "copy",
        "source_path": selected_path.copy(),
        "source_name": button["name"],
        "used": False,
        "waiting_for_paste": True,
    }
    bot_manager.mark_dirty()
    await update.message.reply_text(f"📋 Copied: {button['name']}")
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def cut_button(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    button = bot_manager.get_button_by_path(selected_path)
    if not button:
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    state.clipboard = {
        "button_data": copy.deepcopy(button),
        "action": "cut",
        "source_path": selected_path.copy(),
        "source_name": button["name"],
        "used": False,
        "waiting_for_paste": True,
    }
    bot_manager.mark_dirty()
    await update.message.reply_text(f"✂️ Cut: {button['name']}")
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def paste_button(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    clipboard_data = state.clipboard
    if not clipboard_data or not clipboard_data.get("button_data") or clipboard_data.get("used"):
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    current_path = state.current_button_path
    current_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False)
    selected_path = state.selected_button_path
    selected_button = None
    selected_index = None

    if selected_path and len(selected_path) == len(current_path) + 1:
        selected_index = selected_path[-1]
        if selected_index < len(current_buttons):
            selected_button = current_buttons[selected_index]

    new_button = copy.deepcopy(clipboard_data["button_data"])
    original_name = new_button["name"]
    source_path = clipboard_data.get("source_path", [])
    source_parent_path = source_path[:-1] if len(source_path) > 0 else []
    is_same_level = source_parent_path == current_path

    if selected_button is not None:
        if source_path == selected_path:
            state.clipboard = {
                "button_data": None, "action": None, "source_path": None,
                "source_name": None, "used": False, "waiting_for_paste": False,
            }
            bot_manager.mark_dirty()
            await send_button_editor_keyboard(update, context, user_id=user_id)
            return

        if "sub_buttons" not in selected_button or selected_button["sub_buttons"] is None:
            selected_button["sub_buttons"] = []

        target_sub_buttons = selected_button["sub_buttons"]
        existing_index = None
        for i, btn in enumerate(target_sub_buttons):
            if btn["name"] == original_name:
                existing_index = i
                break

        if existing_index is not None:
            target_sub_buttons[existing_index] = new_button
        else:
            target_sub_buttons.append(new_button)

        target_path_key = str(current_path + [selected_index])
        current_sub_layout = bot_manager.data.get("buttons_layout", {}).get(target_path_key, [])
        new_sub_layout = current_sub_layout + [1] if current_sub_layout else [1] * len(target_sub_buttons)
        bot_manager.data["buttons_layout"][target_path_key] = new_sub_layout

        if clipboard_data.get("action") == "cut":
            bot_manager.delete_button_by_path(source_path)
            if (
                state.selected_button_path
                and len(state.selected_button_path) == len(source_path)
                and state.selected_button_path[-1] == source_path[-1]
            ):
                state.selected_button_path = None

        state.clipboard = {
            "button_data": None, "action": None, "source_path": None,
            "source_name": None, "used": False, "waiting_for_paste": False,
        }
        bot_manager.flush()
        await rebuild_user_layout(user_id, context)
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    if is_same_level:
        state.clipboard = {
            "button_data": None, "action": None, "source_path": None,
            "source_name": None, "used": False, "waiting_for_paste": False,
        }
        bot_manager.mark_dirty()
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    existing_index = None
    for i, btn in enumerate(current_buttons):
        if btn["name"] == original_name:
            existing_index = i
            break

    if existing_index is not None:
        current_buttons[existing_index] = new_button
    else:
        current_buttons.append(new_button)

    current_layout = bot_manager.get_layout_for_current_path(user_id=user_id, for_user=False)
    if current_layout:
        new_layout = current_layout + [1] if existing_index is None else current_layout
    else:
        new_layout = [1] * len(current_buttons)
    bot_manager.save_layout_for_current_path(new_layout, user_id=user_id, for_user=False)

    if clipboard_data.get("action") == "cut":
        bot_manager.delete_button_by_path(source_path)
        if (
            state.selected_button_path
            and len(state.selected_button_path) == len(source_path)
            and state.selected_button_path[-1] == source_path[-1]
        ):
            state.selected_button_path = None

    state.clipboard = {
        "button_data": None, "action": None, "source_path": None,
        "source_name": None, "used": False, "waiting_for_paste": False,
    }
    bot_manager.flush()
    await rebuild_user_layout(user_id, context)
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def cancel_clipboard_operation(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    state.clipboard = {
        "button_data": None, "action": None, "source_path": None,
        "source_name": None, "used": False, "waiting_for_paste": False,
    }
    bot_manager.mark_dirty()
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def arrange_buttons_prompt(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    current_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False)
    if not current_buttons:
        await send_temp_message(update, context, "❌ No buttons")
        return

    state = bot_manager.get_user_state(user_id)
    current_path = state.current_button_path
    location = "Main Menu" if not current_path else bot_manager.get_button_by_path(current_path)["name"]
    total_buttons = len(current_buttons)

    buttons_text = "\n".join([f"{i + 1} {btn['name']}" for i, btn in enumerate(current_buttons)])
    current_layout = bot_manager.get_layout_for_current_path(user_id=user_id, for_user=False)
    if current_layout:
        layout_text = f"Current layout {current_layout} (total {sum(current_layout)} buttons)"
    else:
        layout_text = "Default (one per row)"

    cancel_keyboard = [[KeyboardButton("🚫 Cancel Arrange")]]
    cancel_markup = ReplyKeyboardMarkup(cancel_keyboard, resize_keyboard=True)

    await _send_with_markdown_fallback(
        update.message.reply_text,
        text=(
            f"🔄 Arrange Buttons\n\n"
            f"📍 {location}\n"
            f"📊 Total {total_buttons}\n\n"
            f"{buttons_text}\n\n"
            f"{layout_text}\n\n"
            f"Send row numbers separated by spaces or commas\n"
            f"Ex 1 2 3 or 1,2,3"
        ),
        parse_mode="Markdown",
        reply_markup=cancel_markup,
    )

    state.current_action = "arranging_buttons"
    state.temp_data = {
        "original_buttons": current_buttons.copy(),
        "total_buttons": total_buttons,
        "original_layout": current_layout.copy() if current_layout else [],
    }
    bot_manager.mark_dirty()


async def handle_arrange_buttons(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    text = update.message.text.strip()

    if text == "🚫 Cancel Arrange":
        state = bot_manager.get_user_state(user_id)
        state.current_action = None
        state.temp_data = {}
        bot_manager.mark_dirty()
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    state = bot_manager.get_user_state(user_id)
    temp_data = state.temp_data
    original_buttons = temp_data.get("original_buttons", [])
    total_buttons = temp_data.get("total_buttons", 0)
    original_layout = temp_data.get("original_layout", [])

    if not original_buttons:
        await send_temp_message(update, context, "❌ No buttons")
        state.current_action = None
        state.temp_data = {}
        bot_manager.mark_dirty()
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    lines = [line.strip() for line in text.split("\n") if line.strip()]
    if not lines:
        await send_temp_message(update, context, "❌ No rows. Send at least one row")
        return

    rows_to_rearrange = []
    used_numbers = set()

    for line in lines:
        numbers = []
        parts = line.replace(",", " ").split()
        for part in parts:
            try:
                num = int(part)
                if 1 <= num <= total_buttons:
                    if num in used_numbers:
                        await send_temp_message(update, context, f"❌ Number {num} appears twice")
                        return
                    numbers.append(num)
                    used_numbers.add(num)
                else:
                    await send_temp_message(update, context, f"❌ {num} out of range (1-{total_buttons})")
                    return
            except ValueError:
                continue
        if numbers:
            rows_to_rearrange.append(numbers)

    unchanged_numbers = [i + 1 for i in range(total_buttons) if (i + 1) not in used_numbers]

    reordered_buttons = []
    for num in unchanged_numbers:
        button_index = num - 1
        if button_index < len(original_buttons):
            reordered_buttons.append(original_buttons[button_index])

    for row in rows_to_rearrange:
        for num in row:
            button_index = num - 1
            if button_index < len(original_buttons):
                reordered_buttons.append(original_buttons[button_index])

    if len(reordered_buttons) != total_buttons:
        await send_temp_message(update, context, f"❌ Mismatch. Expected {total_buttons}, got {len(reordered_buttons)}")
        return

    current_path = state.current_button_path
    if not current_path:
        bot_manager.data["buttons"] = reordered_buttons
    else:
        parent_button = bot_manager.get_button_by_path(current_path)
        if parent_button:
            parent_button["sub_buttons"] = reordered_buttons
        else:
            await send_temp_message(update, context, "❌ Parent menu not found")
            return

    final_layout = []
    if unchanged_numbers:
        if original_layout:
            button_index = 0
            unchanged_set = set(unchanged_numbers)
            for row_count in original_layout:
                row_unchanged = []
                for _ in range(row_count):
                    if button_index < len(original_buttons):
                        if (button_index + 1) in unchanged_set:
                            row_unchanged.append(button_index + 1)
                        button_index += 1
                if row_unchanged:
                    final_layout.append(len(row_unchanged))
            if not final_layout:
                final_layout = [1] * len(unchanged_numbers)
        else:
            final_layout = [1] * len(unchanged_numbers)

    for row in rows_to_rearrange:
        final_layout.append(len(row))

    bot_manager.save_layout_for_current_path(final_layout, user_id=user_id, for_user=False)

    user_layout = []
    button_index = 0
    for row_count in final_layout:
        visible_in_row = 0
        for _ in range(row_count):
            if button_index < len(reordered_buttons):
                btn = reordered_buttons[button_index]
                if not btn.get("hidden", False):
                    visible_in_row += 1
                button_index += 1
        if visible_in_row > 0:
            user_layout.append(visible_in_row)

    bot_manager.save_layout_for_current_path(user_layout, user_id=user_id, for_user=True)
    await rebuild_user_layout(user_id, context)

    state.current_action = None
    state.temp_data = {}
    bot_manager.flush()
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def add_new_button_prompt(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    state.current_action = "adding_button_name"
    state.temp_data = {}
    bot_manager.mark_dirty()
    keyboard = [[KeyboardButton("🚫 Cancel")]]
    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    await update.message.reply_text("❇️ Enter button name", reply_markup=reply_markup)


async def add_sub_button_prompt(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_temp_message(update, context, "⚠️ Select a button first")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    selected_button = bot_manager.get_button_by_path(selected_path)
    if not selected_button:
        await send_temp_message(update, context, "❌ Not found")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    if "sub_buttons" not in selected_button:
        selected_button["sub_buttons"] = []
    state.current_action = "adding_button_name"
    state.temp_data = {"parent_button_path": selected_path, "adding_sub_button": True}
    bot_manager.mark_dirty()
    keyboard = [[KeyboardButton("🚫 Cancel")]]
    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    await update.message.reply_text(
        f"❇️ Enter name for button inside:\n📁 {selected_button['name']}",
        reply_markup=reply_markup,
    )


async def handle_new_button_name(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        if update.message.text == "🚫 Cancel":
            state = bot_manager.get_user_state(user_id)
            state.current_action = None
            state.temp_data = {}
            bot_manager.mark_dirty()
            await send_button_editor_keyboard(update, context, user_id=user_id)
            return

        text = update.message.text.strip()
        if not text:
            return

        if "," in text:
            button_names = [name.strip() for name in text.split(",") if name.strip()]
        else:
            lines = [line.strip() for line in text.splitlines() if line.strip()]
            button_names = lines if len(lines) > 1 else [text]

        if not button_names:
            await send_temp_message(update, context, "❌ No valid names")
            return

        state = bot_manager.get_user_state(user_id)
        temp_data = state.temp_data

        seen = set()
        duplicates = [name for name in button_names if name in seen or seen.add(name)]
        if duplicates:
            await send_temp_message(update, context, f"❌ Duplicates {', '.join(duplicates)}")
            return

        current_path_before = state.current_button_path.copy()

        if temp_data.get("adding_sub_button"):
            parent_path = temp_data.get("parent_button_path")
            parent_button = bot_manager.get_button_by_path(parent_path)
            if not parent_button:
                await send_temp_message(update, context, "❌ Parent not found")
                return
            if "sub_buttons" not in parent_button:
                parent_button["sub_buttons"] = []

            existing_sub = [btn["name"] for btn in parent_button["sub_buttons"]]
            duplicate_sub = [name for name in button_names if name in existing_sub]
            if duplicate_sub:
                await send_temp_message(update, context, f"⚠️ Already in menu {', '.join(duplicate_sub)}")
                return

            for name in button_names:
                parent_button["sub_buttons"].append({
                    "name": name, "sub_buttons": [], "posts": [], "hidden": False,
                })

            parent_path_key = str(parent_path)
            current_sub_layout = bot_manager.data.get("buttons_layout", {}).get(parent_path_key, [])
            new_layout = current_sub_layout + [1] * len(button_names) if current_sub_layout else [1] * len(parent_button["sub_buttons"])
            bot_manager.data["buttons_layout"][parent_path_key] = new_layout

            state.current_button_path = parent_path
            state.selected_button_path = None
            await rebuild_user_layout(user_id, context)
        else:
            current_buttons = bot_manager.get_current_buttons(user_id=user_id, for_user=False)
            existing_names = [btn["name"] for btn in current_buttons]
            duplicate_existing = [name for name in button_names if name in existing_names]
            if duplicate_existing:
                await send_temp_message(update, context, f"⚠️ Already exist {', '.join(duplicate_existing)}")
                return

            for name in button_names:
                current_buttons.append({
                    "name": name, "sub_buttons": [], "posts": [], "hidden": False,
                })

            current_layout = bot_manager.get_layout_for_current_path(user_id=user_id, for_user=False)
            new_layout = current_layout + [1] * len(button_names) if current_layout else [1] * len(current_buttons)
            bot_manager.save_layout_for_current_path(new_layout, user_id=user_id, for_user=False)
            state.current_button_path = current_path_before
            await rebuild_user_layout(user_id, context)

        state.current_action = None
        state.temp_data = {}
        bot_manager.flush()
        await send_button_editor_keyboard(update, context, user_id=user_id)
    except Exception as e:
        logger.exception(f"Error in handle_new_button_name: {e}")
        await send_temp_message(update, context, f"❌ Error {str(e)}")


async def edit_button_name_prompt(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_temp_message(update, context, "⚠️ Select a button first")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    selected_button = bot_manager.get_button_by_path(selected_path)
    if not selected_button:
        await send_temp_message(update, context, "❌ Not found")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    state.current_action = "editing_button_name"
    state.temp_data = {"editing_button_path": selected_path}
    bot_manager.mark_dirty()
    keyboard = [[KeyboardButton("🚫 Cancel")]]
    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    await update.message.reply_text(f"📝 Enter new name for\n {selected_button['name']}", reply_markup=reply_markup)


async def handle_edit_button_name(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        if update.message.text == "🚫 Cancel":
            state = bot_manager.get_user_state(user_id)
            state.current_action = None
            state.temp_data = {}
            bot_manager.mark_dirty()
            await send_button_editor_keyboard(update, context, user_id=user_id)
            return

        new_name = update.message.text.strip()
        state = bot_manager.get_user_state(user_id)
        editing_path = state.temp_data.get("editing_button_path")
        if not editing_path:
            await send_temp_message(update, context, "❌ Not found")
            return
        button = bot_manager.get_button_by_path(editing_path)
        if not button:
            await send_temp_message(update, context, "❌ Not found")
            return

        parent_path = editing_path[:-1]
        for btn in bot_manager.get_buttons_by_path(parent_path):
            if btn["name"] == new_name and btn != button:
                await send_temp_message(update, context, f"❌ '{new_name}' already exists")
                return

        button["name"] = new_name
        state.current_action = None
        state.temp_data = {}
        bot_manager.flush()
        await send_button_editor_keyboard(update, context, user_id=user_id)
    except Exception as e:
        logger.exception(f"Error in handle_edit_button_name: {e}")
        await send_temp_message(update, context, "❌ Error")


async def delete_button_prompt(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_temp_message(update, context, "⚠️ Select a button first")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    selected_button = bot_manager.get_button_by_path(selected_path)
    if not selected_button:
        await send_temp_message(update, context, "❌ Not found")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    keyboard = [[KeyboardButton("✅ Confirm Delete"), KeyboardButton("🚫 Cancel Delete")]]
    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    state.temp_data = {"pending_deletion": selected_path, "button_name": selected_button["name"]}
    bot_manager.mark_dirty()
    await update.message.reply_text(f"⚠️ Delete {selected_button['name']}?", reply_markup=reply_markup)


async def execute_button_deletion(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        state = bot_manager.get_user_state(user_id)
        selected_path = state.temp_data.get("pending_deletion")
        if not selected_path:
            await send_temp_message(update, context, "❌ No button selected")
            return
        if bot_manager.delete_button_by_path(selected_path):
            state.selected_button_path = None
            state.post_editor_selected_button = None
            state.temp_data = {}
            current_path = state.current_button_path
            if current_path and len(current_path) >= len(selected_path):
                if all(current_path[i] == selected_path[i] for i in range(len(selected_path))):
                    state.current_button_path = []
            bot_manager.flush()
            await rebuild_user_layout(user_id, context)
            await send_button_editor_keyboard(update, context, user_id=user_id)
        else:
            await send_temp_message(update, context, "❌ Failed")
    except Exception as e:
        logger.exception(f"Error in execute_button_deletion: {e}")
        await send_temp_message(update, context, "❌ Error")


async def cancel_button_deletion(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    state.temp_data = {}
    bot_manager.mark_dirty()
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def toggle_button_visibility(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path
    if not selected_path:
        await send_temp_message(update, context, "⚠️ Select a button first")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    button = bot_manager.get_button_by_path(selected_path)
    if not button:
        await send_temp_message(update, context, "❌ Not found")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return
    button["hidden"] = not button.get("hidden", False)
    bot_manager.flush()
    await rebuild_user_layout(user_id, context)
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def handle_button_editor_selection(update, context, button_index, button, button_path, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.selected_button_path

    current_button = bot_manager.get_button_by_path(button_path)
    if not current_button:
        await update.message.reply_text("❌ Not found")
        await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    if selected_path and selected_path == button_path:
        if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
            state.current_button_path = button_path
            state.selected_button_path = None
            bot_manager.mark_dirty()
            await rebuild_user_layout(user_id, context)
            await send_button_editor_keyboard(update, context, user_id=user_id)
        else:
            state.selected_button_path = None
            bot_manager.mark_dirty()
            await send_button_editor_keyboard(update, context, user_id=user_id)
        return

    state.selected_button_path = button_path
    bot_manager.mark_dirty()
    await send_button_editor_keyboard(update, context, user_id=user_id)


async def handle_post_editor_selection(update, context, button_path, button, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    selected_path = state.post_editor_selected_button

    current_button = bot_manager.get_button_by_path(button_path)
    if not current_button:
        await update.message.reply_text("❌ Not found")
        await send_post_editor_keyboard(update, context, user_id=user_id)
        return

    if selected_path and selected_path == button_path:
        if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
            state.current_button_path = button_path
            state.post_editor_selected_button = None
            bot_manager.mark_dirty()
            await rebuild_user_layout(user_id, context)
            await send_post_editor_keyboard(update, context, user_id=user_id)
        else:
            state.post_editor_selected_button = None
            bot_manager.mark_dirty()
            await send_post_editor_keyboard(update, context, user_id=user_id)
        return

    state.post_editor_selected_button = button_path
    bot_manager.mark_dirty()

    if button.get("posts"):
        posts = button["posts"]
        if len(posts) > 5:
            await send_posts_with_progress(update, context, posts, user_id=user_id, show_management=True)
        else:
            for post in posts:
                if user_id in active_send_tasks:
                    break
                await send_post(update, context, post, show_management=True, user_id=user_id)
                await asyncio.sleep(0.05)

    await send_post_editor_keyboard(update, context, user_id=user_id)


async def handle_normal_button_press(update, context, button_path, button, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    is_admin = bot_manager.is_admin(user_id)

    if button.get("hidden", False) and not is_admin:
        await update.message.reply_text("⛔ Not available")
        return

    if button.get("posts"):
        posts = button["posts"]
        if len(posts) > 5:
            await send_posts_with_progress(update, context, posts, user_id=user_id, show_management=False)
        else:
            for post in posts:
                if user_id in active_send_tasks:
                    break
                await send_post(update, context, post, show_management=False, user_id=user_id)
                await asyncio.sleep(0.05)
    else:
        if not button.get("sub_buttons") and not is_admin:
            await update.message.reply_text(button["name"])

    if button.get("sub_buttons") and len(button.get("sub_buttons", [])) > 0:
        state.current_button_path = button_path
        state.selected_button_path = None
        state.post_editor_selected_button = None
        bot_manager.mark_dirty()
        await rebuild_user_layout(user_id, context)

    if is_admin and state.button_editor_active:
        await send_button_editor_keyboard(update, context, user_id=user_id)
    elif is_admin and state.post_editor_active:
        await send_post_editor_keyboard(update, context, user_id=user_id)
    else:
        await send_normal_user_keyboard(update, context, user_id=user_id)


async def add_post_prompt(update, context):
    user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    if not state.post_editor_active:
        await send_temp_message(update, context, "⚠️ Activate Content Editor first")
        return
    post_editor_selected = state.post_editor_selected_button
    if post_editor_selected:
        selected_button = bot_manager.get_button_by_path(post_editor_selected)
        if selected_button:
            location_name = selected_button["name"]
            state.current_action = "adding_multiple_posts_to_button"
            state.temp_data = {"target_type": "button", "target_path": post_editor_selected}
        else:
            await send_temp_message(update, context, "❌ Not found")
            return
    else:
        current_path = state.current_button_path
        location_name = "Main Menu" if not current_path else bot_manager.get_button_by_path(current_path)["name"]
        state.current_action = "adding_multiple_posts_to_menu"
    bot_manager.mark_dirty()
    context.user_data["pending_posts"] = []
    context.user_data["location_name"] = location_name
    keyboard = [[KeyboardButton("✅ Completed"), KeyboardButton("🚫 Cancel")]]
    reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
    await update.message.reply_text(
        "➕ Adding Messages\n\nSend messages\nPress ✅ Completed when finished",
        reply_markup=reply_markup,
    )


async def handle_collecting_multiple_posts(update, context, action):
    user_id = update.effective_user.id
    text = update.message.text if update.message.text else ""

    if text == "✅ Completed":
        pending_posts = context.user_data.get("pending_posts", [])
        if not pending_posts:
            context.user_data.pop("pending_posts", None)
            context.user_data.pop("location_name", None)
            state = bot_manager.get_user_state(user_id)
            state.current_action = None
            bot_manager.mark_dirty()
            await send_post_editor_keyboard(update, context, user_id=user_id)
            return
        state = bot_manager.get_user_state(user_id)
        try:
            if action == "adding_multiple_posts_to_button":
                target_path = state.temp_data.get("target_path")
                target_button = bot_manager.get_button_by_path(target_path)
                if target_button:
                    target_button.setdefault("posts", []).extend(pending_posts)
            elif action == "adding_multiple_posts_to_menu":
                current_path = state.current_button_path
                if not current_path:
                    bot_manager.data["main_posts"].extend(pending_posts)
                else:
                    current_button = bot_manager.get_button_by_path(current_path)
                    if current_button:
                        current_button.setdefault("posts", []).extend(pending_posts)
        except Exception as e:
            logger.error(f"Error saving posts: {e}")
            return
        context.user_data.pop("pending_posts", None)
        context.user_data.pop("location_name", None)
        state.current_action = None
        state.temp_data = {}
        bot_manager.flush()
        await send_post_editor_keyboard(update, context, user_id=user_id)
        return

    if text == "🚫 Cancel":
        context.user_data.pop("pending_posts", None)
        context.user_data.pop("location_name", None)
        state = bot_manager.get_user_state(user_id)
        state.current_action = None
        state.temp_data = {}
        bot_manager.mark_dirty()
        await send_post_editor_keyboard(update, context, user_id=user_id)
        return

    post_data = await create_post_data_with_any_file(update.message)
    if not post_data:
        await send_temp_message(update, context, "⚠️ Unsupported type")
        return
    context.user_data.setdefault("pending_posts", []).append(post_data)


async def handle_edit_post(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        text = update.message.text if update.message.text else ""
        if text in ["🚫 Cancel", "🚫 Cancel Input", "🚫 Cancel Edit Post"]:
            state = bot_manager.get_user_state(user_id)
            state.current_action = None
            state.editing_post = None
            state.temp_data = {}
            context.user_data.pop("pending_edit_post", None)
            bot_manager.mark_dirty()
            await send_post_editor_keyboard(update, context, user_id=user_id)
            return
        if text == "✅ Completed":
            pending_post = context.user_data.get("pending_edit_post")
            state = bot_manager.get_user_state(user_id)
            editing_post = state.editing_post
            if not pending_post or not editing_post:
                await send_temp_message(update, context, "❌ No content to save")
                state.current_action = None
                state.editing_post = None
                bot_manager.mark_dirty()
                await send_post_editor_keyboard(update, context, user_id=user_id)
                return
            if bot_manager.find_and_update_post(editing_post, pending_post):
                state.current_action = None
                state.editing_post = None
                context.user_data.pop("pending_edit_post", None)
                bot_manager.flush()
                await send_post(update, context, pending_post, show_management=True, user_id=user_id)
                await send_post_editor_keyboard(update, context, user_id=user_id)
            else:
                await send_temp_message(update, context, "❌ Failed")
                state.current_action = None
                state.editing_post = None
                context.user_data.pop("pending_edit_post", None)
                bot_manager.mark_dirty()
                await send_post_editor_keyboard(update, context, user_id=user_id)
            return
        new_post_data = await create_post_data_with_any_file(update.message)
        if not new_post_data:
            await send_temp_message(update, context, "⚠️ Unsupported type")
            return
        context.user_data["pending_edit_post"] = new_post_data
        keyboard = [[KeyboardButton("✅ Completed"), KeyboardButton("🚫 Cancel Edit Post")]]
        reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
        await update.message.reply_text("✅ New content received", reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error in handle_edit_post: {e}")
        await send_temp_message(update, context, "❌ Error")


async def handle_callback_query(update, context):
    try:
        query = update.callback_query
        user_id = update.effective_user.id
        data = query.data

        if data.startswith("stop_send_"):
            task_id = data.replace("stop_send_", "")
            await cancel_sending(update, context, user_id, task_id)
            return

        await query.answer()

        if data == "none":
            return

        if not bot_manager.is_admin(user_id):
            await query.answer("⛔ Access denied", show_alert=True)
            return

        if data.startswith("delete_post_"):
            await handle_delete_post(update, context, data, user_id=user_id)
        elif data.startswith("edit_post_"):
            await handle_edit_post_callback(update, context, data, user_id=user_id)
        elif data.startswith("app_title_"):
            await handle_edit_app_audio_meta_callback(update, context, data, field="app_title", user_id=user_id)
        elif data.startswith("app_performer_"):
            await handle_edit_app_audio_meta_callback(update, context, data, field="app_performer", user_id=user_id)
        elif data.startswith("confirm_delete_"):
            await execute_delete_post(update, context, data, user_id=user_id)
        elif data == "cancel_delete" or data.startswith("cancel_delete_"):
            await cancel_delete(update, context, data=data, user_id=user_id)
    except Exception as e:
        logger.exception(f"Error handling callback query: {e}")


async def handle_edit_app_audio_meta_callback(update, context, data, field, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        prefix = "app_title_" if field == "app_title" else "app_performer_"
        post_id = data.replace(prefix, "", 1)
        post_to_edit = context.user_data.get(f"post_{post_id}")
        if not post_to_edit:
            await update.callback_query.answer("❌ الملف غير موجود، أعد فتح الزر", show_alert=True)
            return
        if post_to_edit.get("type") != "audio":
            await update.callback_query.answer("⚠️ هذه الميزة خاصة بالملفات الصوتية فقط", show_alert=True)
            return

        state = bot_manager.get_user_state(user_id)
        state.current_action = "editing_app_title" if field == "app_title" else "editing_app_performer"
        state.editing_post = post_to_edit
        state.temp_data = {
            "meta_field": field,
            "meta_post_id": post_id,
            "meta_chat_id": update.callback_query.message.chat_id,
            "meta_msg_id": update.callback_query.message.message_id,
        }
        bot_manager.mark_dirty()

        current_val = post_to_edit.get(field)
        if field == "app_title":
            prompt = "🏷️ أرسل العنوان الذي سيظهر في التطبيق فقط لهذا الملف الصوتي:"
            if current_val:
                prompt += f"\n\nالعنوان الحالي للتطبيق: {current_val}"
            else:
                default_val = post_to_edit.get("title") or post_to_edit.get("file_name") or "غير محدد"
                prompt += f"\n(حالياً غير مضاف — يعرض التطبيق عنوان الملف: {default_val})"
        else:
            prompt = "🎙️ أرسل اسم المؤدي الذي سيظهر في التطبيق فقط لهذا الملف الصوتي:"
            if current_val:
                prompt += f"\n\nالمؤدي الحالي للتطبيق: {current_val}"
            else:
                default_val = post_to_edit.get("performer") or "غير محدد"
                prompt += f"\n(حالياً غير مضاف — يعرض التطبيق مؤدي الملف: {default_val})"

        buttons_row = [KeyboardButton("🚫 إلغاء")]
        if current_val:
            buttons_row.insert(0, KeyboardButton("🗑 مسح القيمة"))
        reply_markup = ReplyKeyboardMarkup([buttons_row], resize_keyboard=True)
        await update.callback_query.message.reply_text(prompt, reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error starting app audio metadata edit: {e}")
        await update.callback_query.answer("❌ Error", show_alert=True)


async def handle_edit_app_audio_meta(update, context, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        text = (update.message.text or "").strip() if update.message and update.message.text else ""
        state = bot_manager.get_user_state(user_id)
        field = (state.temp_data or {}).get("meta_field") or (
            "app_title" if state.current_action == "editing_app_title" else "app_performer"
        )
        post_id = (state.temp_data or {}).get("meta_post_id")
        meta_chat_id = (state.temp_data or {}).get("meta_chat_id")
        meta_msg_id = (state.temp_data or {}).get("meta_msg_id")

        if text in ["🚫 إلغاء", "🚫 Cancel", "🚫 Cancel Input", "🚫 Cancel Edit Post"]:
            state.current_action = None
            state.editing_post = None
            state.temp_data = {}
            bot_manager.mark_dirty()
            await send_post_editor_keyboard(update, context, user_id=user_id)
            return

        if not text:
            await send_temp_message(update, context, "⚠️ أرسل نصاً صحيحاً أو اضغط إلغاء")
            return

        old_post = state.editing_post
        if not old_post:
            state.current_action = None
            state.temp_data = {}
            bot_manager.mark_dirty()
            await send_temp_message(update, context, "❌ لم يتم العثور على الملف الصوتي")
            await send_post_editor_keyboard(update, context, user_id=user_id)
            return

        updated_post = dict(old_post)
        cleared = text == "🗑 مسح القيمة"
        if cleared:
            updated_post.pop(field, None)
        else:
            updated_post[field] = text

        if bot_manager.find_and_update_post(old_post, updated_post):
            state.current_action = None
            state.editing_post = None
            state.temp_data = {}
            if post_id:
                context.user_data[f"post_{post_id}"] = updated_post
            bot_manager.flush()

            if meta_chat_id and meta_msg_id and post_id:
                try:
                    await context.bot.edit_message_reply_markup(
                        chat_id=meta_chat_id,
                        message_id=meta_msg_id,
                        reply_markup=build_post_management_keyboard(updated_post, post_id),
                    )
                except Exception:
                    pass

            if cleared:
                confirm = "✅ تم المسح — سيعرض التطبيق بيانات الملف الأصلية"
            elif field == "app_title":
                confirm = f"✅ تم حفظ عنوان التطبيق:\n{text}"
            else:
                confirm = f"✅ تم حفظ مؤدي التطبيق:\n{text}"
            await update.message.reply_text(confirm)
            await send_post_editor_keyboard(update, context, user_id=user_id)
        else:
            state.current_action = None
            state.editing_post = None
            state.temp_data = {}
            bot_manager.mark_dirty()
            await send_temp_message(update, context, "❌ تعذر تحديث الملف")
            await send_post_editor_keyboard(update, context, user_id=user_id)
    except Exception as e:
        logger.exception(f"Error in handle_edit_app_audio_meta: {e}")
        await send_temp_message(update, context, "❌ Error")


async def handle_delete_post(update, context, data, user_id=None):
    try:
        post_id = data.replace("delete_post_", "")
        post_to_delete = context.user_data.get(f"post_{post_id}")
        if not post_to_delete:
            await update.callback_query.answer("❌ Not found", show_alert=True)
            return
        keyboard = [[
            InlineKeyboardButton("✅ Yes", callback_data=f"confirm_delete_{post_id}"),
            InlineKeyboardButton("🚫 No", callback_data=f"cancel_delete_{post_id}"),
        ]]
        reply_markup = InlineKeyboardMarkup(keyboard)
        await update.callback_query.edit_message_reply_markup(reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error in delete post: {e}")


async def handle_edit_post_callback(update, context, data, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        post_id = data.replace("edit_post_", "")
        post_to_edit = context.user_data.get(f"post_{post_id}")
        if not post_to_edit:
            await update.callback_query.answer("❌ Not found", show_alert=True)
            return
        await update.callback_query.message.delete()
        state = bot_manager.get_user_state(user_id)
        state.current_action = "editing_post"
        state.editing_post = post_to_edit
        bot_manager.mark_dirty()
        keyboard = [[KeyboardButton("✅ Completed"), KeyboardButton("🚫 Cancel Edit Post")]]
        reply_markup = ReplyKeyboardMarkup(keyboard, resize_keyboard=True)
        await update.callback_query.message.reply_text("📃 Send new content", reply_markup=reply_markup)
    except Exception as e:
        logger.exception(f"Error editing post: {e}")
        await update.callback_query.answer("❌ Error", show_alert=True)


async def execute_delete_post(update, context, data, user_id=None):
    if user_id is None:
        user_id = update.effective_user.id
    try:
        post_id = data.replace("confirm_delete_", "")
        post_to_delete = context.user_data.get(f"post_{post_id}")
        if not post_to_delete:
            await update.callback_query.answer("❌ Not found", show_alert=True)
            return
        if bot_manager.find_and_delete_post(post_to_delete):
            bot_manager.flush()
            try:
                await update.callback_query.message.delete()
            except Exception:
                pass
            await send_current_posts(update, context, user_id=user_id)
            await send_post_editor_keyboard(update, context, user_id=user_id)
        else:
            await update.callback_query.answer("❌ Failed", show_alert=True)
    except Exception as e:
        logger.exception(f"Error executing deletion: {e}")
        await update.callback_query.answer("❌ Error", show_alert=True)


async def cancel_delete(update, context, data="cancel_delete", user_id=None):
    post_id = data.replace("cancel_delete_", "", 1) if data.startswith("cancel_delete_") else None
    if post_id and f"post_{post_id}" in context.user_data:
        post = context.user_data[f"post_{post_id}"]
        await update.callback_query.edit_message_reply_markup(
            reply_markup=build_post_management_keyboard(post, post_id)
        )
        return
    for key in context.user_data:
        if key.startswith("post_"):
            fallback_id = key.replace("post_", "")
            post = context.user_data[key]
            await update.callback_query.edit_message_reply_markup(
                reply_markup=build_post_management_keyboard(post, fallback_id)
            )
            return
    try:
        await update.callback_query.message.delete()
    except Exception:
        pass


async def handle_text_commands(update, context, text, user_id):
    state = bot_manager.get_user_state(user_id)
    stop_user_sending(user_id)

    if text == "📂 Main Menu":
        await handle_main_menu(update, context)
    elif text == "🔙 Back":
        await handle_back_navigation(update, context)
    elif text == "🎛 Button Editor":
        await start_button_editor(update, context)
    elif text == "📝 Content Editor":
        await start_post_editor(update, context)
    elif text == "🛑 Stop Button Editor":
        await stop_button_editor(update, context)
    elif text == "🛑 Stop Content Editor":
        await stop_post_editor(update, context)
    elif text == "➕ Add Button":
        if not state.button_editor_active:
            await send_temp_message(update, context, "⚠️ Activate Button Editor first")
            return
        await add_new_button_prompt(update, context, user_id=user_id)
    elif text == "➕ Add Internal Button":
        if not state.button_editor_active:
            await send_temp_message(update, context, "⚠️ Activate Button Editor first")
            return
        await add_sub_button_prompt(update, context, user_id=user_id)
    elif text == "📝 Edit Button Name":
        await edit_button_name_prompt(update, context, user_id=user_id)
    elif text == "🗑 Delete Button":
        await delete_button_prompt(update, context, user_id=user_id)
    elif text == "✅ Confirm Delete":
        await execute_button_deletion(update, context, user_id=user_id)
    elif text == "🚫 Cancel Delete":
        await cancel_button_deletion(update, context, user_id=user_id)
    elif text == "👁️ Hide/Show":
        await toggle_button_visibility(update, context, user_id=user_id)
    elif text == "➕ Add Message":
        if not state.post_editor_active:
            await send_temp_message(update, context, "⚠️ Activate Content Editor first")
            return
        await add_post_prompt(update, context)
    elif text == "📋 Copy Button":
        await copy_button(update, context, user_id=user_id)
    elif text == "✂️ Cut Button":
        await cut_button(update, context, user_id=user_id)
    elif text == "📌 Paste Button":
        await paste_button(update, context, user_id=user_id)
    elif text == "🚫 Cancel Clipboard":
        await cancel_clipboard_operation(update, context, user_id=user_id)
    elif text == "🔄 Arrange Buttons":
        if not state.button_editor_active:
            await send_temp_message(update, context, "⚠️ Activate Button Editor first")
            return
        await arrange_buttons_prompt(update, context, user_id=user_id)
    elif text == "🚫 Cancel Arrange":
        state.current_action = None
        state.temp_data = {}
        bot_manager.mark_dirty()
        await send_button_editor_keyboard(update, context, user_id=user_id)
    elif text == "✅ Completed":
        action = state.current_action
        if action in ["adding_multiple_posts_to_button", "adding_multiple_posts_to_menu"]:
            await handle_collecting_multiple_posts(update, context, action)
        elif action == "editing_post":
            await handle_edit_post(update, context, user_id=user_id)
    elif text == "🚫 Cancel":
        action = state.current_action
        if action == "editing_post":
            await handle_edit_post(update, context, user_id=user_id)
            return
        if action in ["adding_multiple_posts_to_button", "adding_multiple_posts_to_menu"]:
            await handle_collecting_multiple_posts(update, context, action)
            return
        state.current_action = None
        state.temp_data = {}
        bot_manager.mark_dirty()
        if state.button_editor_active:
            await send_button_editor_keyboard(update, context, user_id=user_id)
        elif state.post_editor_active:
            await send_post_editor_keyboard(update, context, user_id=user_id)
        else:
            await send_main_keyboard(update, context, user_id=user_id)
    elif text == "🚫 Cancel Edit Post":
        await handle_edit_post(update, context, user_id=user_id)


async def handle_button_press(update, context, text):
    user_id = update.effective_user.id
    state = bot_manager.get_user_state(user_id)
    is_admin = bot_manager.is_admin(user_id)

    if is_admin:
        stop_user_sending(user_id)

    all_buttons = bot_manager.get_current_buttons(for_user=False, user_id=user_id) or []
    clean_text = text.replace("✅ ", "").replace("👻 ", "").replace("📁 ", "")

    for i, button in enumerate(all_buttons):
        if button is None:
            continue
        clean_button_name = button.get("name", "").replace("✅ ", "").replace("👻 ", "").replace("📁 ", "")
        if clean_button_name == clean_text:
            current_path = state.current_button_path or []
            button_path = list(current_path) + [i]

            if button.get("hidden", False) and not is_admin:
                await send_temp_message(update, context, "⛔ Not available")
                return

            if is_admin and state.button_editor_active:
                await handle_button_editor_selection(update, context, i, button, button_path, user_id=user_id)
                return
            if is_admin and state.post_editor_active:
                await handle_post_editor_selection(update, context, button_path, button, user_id=user_id)
                return

            await handle_normal_button_press(update, context, button_path, button, user_id=user_id)
            return


async def handle_message(update, context):
    try:
        if not update.effective_user:
            return
        user_id = update.effective_user.id
        text = update.message.text if update.message and update.message.text else ""

        state = bot_manager.get_user_state(user_id)
        current_action = state.current_action
        is_admin = bot_manager.is_admin(user_id)

        if is_admin and current_action:
            if current_action == "adding_button_name":
                await handle_new_button_name(update, context, user_id=user_id)
                return
            if current_action == "editing_button_name":
                await handle_edit_button_name(update, context, user_id=user_id)
                return
            if current_action == "arranging_buttons":
                await handle_arrange_buttons(update, context, user_id=user_id)
                return
            if current_action in ["adding_multiple_posts_to_button", "adding_multiple_posts_to_menu"]:
                await handle_collecting_multiple_posts(update, context, current_action)
                return
            if current_action == "editing_post":
                await handle_edit_post(update, context, user_id=user_id)
                return
            if current_action in ["editing_app_title", "editing_app_performer"]:
                await handle_edit_app_audio_meta(update, context, user_id=user_id)
                return

        if not is_admin:
            if text:
                if text == "🔙 Back":
                    await handle_back_navigation(update, context)
                elif text == "📂 Main Menu":
                    await handle_main_menu(update, context)
                else:
                    await handle_button_press(update, context, text)
            return

        if text:
            control_buttons = [
                "🔙 Back", "📂 Main Menu", "🎛 Button Editor", "📝 Content Editor",
                "🛑 Stop Button Editor", "🛑 Stop Content Editor", "➕ Add Button",
                "➕ Add Internal Button", "➕ Add Message", "📝 Edit Button Name",
                "🗑 Delete Button", "👁️ Hide/Show", "✅ Confirm Delete", "🚫 Cancel Delete",
                "✅ Completed", "🚫 Cancel", "🚫 Cancel Edit Post",
                "📋 Copy Button", "✂️ Cut Button", "📌 Paste Button", "🚫 Cancel Clipboard",
                "🔄 Arrange Buttons", "🚫 Cancel Arrange",
            ]
            if text in control_buttons:
                await handle_text_commands(update, context, text, user_id)
                return
            await handle_button_press(update, context, text)
            return

        if update.message and (
            update.message.photo or update.message.video or update.message.document
            or update.message.audio or update.message.voice or update.message.sticker
            or update.message.animation
        ):
            if current_action in ["adding_multiple_posts_to_button", "adding_multiple_posts_to_menu"]:
                await handle_collecting_multiple_posts(update, context, current_action)
                return
            if current_action == "editing_post":
                await handle_edit_post(update, context, user_id=user_id)
                return

    except Exception as e:
        logger.exception(f"Error in handle_message: {e}")
        if update.message:
            await send_temp_message(update, context, f"❌ Error\n{str(e)}")


async def set_update_command(update, context):
    try:
        user_id = update.effective_user.id
        if not bot_manager.is_admin(user_id):
            return
        args = context.args or []
        if len(args) < 2:
            await update.message.reply_text(
                "📌 طريقة نشر تحديث للتطبيق:\n"
                "/set_update <رقم_الإصدار> <رابط_التحميل> [ملاحظات التحديث]\n\n"
                "مثال:\n"
                "/set_update 2 https://example.com/app.apk تحسينات وميزات جديدة\n\n"
                "ولإخفاء إشعار التحديث:\n"
                "/clear_update"
            )
            return
        try:
            version_code = int(args[0])
        except ValueError:
            await update.message.reply_text("⚠️ رقم الإصدار يجب أن يكون رقماً صحيحاً (مثل: 2)")
            return
        download_url = args[1].strip()
        if not (download_url.startswith("https://") or download_url.startswith("http://")):
            await update.message.reply_text("⚠️ الرابط يجب أن يبدأ بـ https://")
            return
        release_notes = " ".join(args[2:]).strip() if len(args) > 2 else ""
        bot_manager.publish_app_update(
            version_code=version_code,
            download_url=download_url,
            release_notes=release_notes,
        )
        await update.message.reply_text(
            f"✅ تم نشر تنبيه تحديث التطبيق (الإصدار {version_code}) وسيظهر فوراً في التطبيق."
        )
    except Exception as e:
        logger.exception(f"Error in set_update_command: {e}")


async def clear_update_command(update, context):
    try:
        user_id = update.effective_user.id
        if not bot_manager.is_admin(user_id):
            return
        bot_manager.clear_app_update()
        await update.message.reply_text("✅ تم إزالة تنبيه تحديث التطبيق.")
    except Exception as e:
        logger.exception(f"Error in clear_update_command: {e}")


async def update_status_command(update, context):
    try:
        user_id = update.effective_user.id
        if not bot_manager.is_admin(user_id):
            return
        info = bot_manager.get_live_app_update()
        if not info:
            await update.message.reply_text("ℹ️ لا يوجد تحديث منشور حالياً للتطبيق.")
            return
        rel_num = info.get("release_number") or info.get("latest_version_code", "?")
        rel_title = info.get("release_title") or info.get("latest_version_name") or f"Update {rel_num}"
        rel_tag = info.get("release_tag") or f"v{rel_num}"
        dl_url = info.get("download_url", "")
        notes = info.get("release_notes", "")
        pub_at = info.get("published_at") or info.get("updated_at", "")
        sha = info.get("signing_sha256", "")
        lines = [
            f"📱 آخر إصدار منشور: {rel_title} ({rel_tag} • رقم #{rel_num})",
            f"🔗 رابط التحميل المباشر:\n{dl_url}",
        ]
        if notes:
            lines.append(f"📝 ملاحظات الإصدار:\n{notes}")
        if pub_at:
            lines.append(f"🕒 تاريخ النشر: {pub_at}")
        if sha:
            lines.append(f"🔐 بصمة التوقيع (SHA-256): {sha[:16]}...")
        await update.message.reply_text("\n\n".join(lines))
    except Exception as e:
        logger.exception(f"Error in update_status_command: {e}")


def main():
    request = HTTPXRequest(connection_pool_size=8)
    application = ApplicationBuilder().token(TOKEN).request(request).build()

    application.add_handler(CommandHandler("start", start_command))
    application.add_handler(CommandHandler("set_update", set_update_command))
    application.add_handler(CommandHandler("clear_update", clear_update_command))
    application.add_handler(CommandHandler("update_status", update_status_command))
    application.add_handler(CallbackQueryHandler(handle_callback_query))
    application.add_handler(MessageHandler(filters.TEXT & ~filters.COMMAND, handle_message))
    application.add_handler(MessageHandler(
        filters.PHOTO | filters.VIDEO | filters.Document.ALL | filters.AUDIO
        | filters.VOICE | filters.Sticker.ALL | filters.ANIMATION,
        handle_message,
    ))

    print("🤖 External Bot Server is running with Firestore...")
    try:
        application.run_polling()
    finally:
        bot_manager.flush()
        print("💾 Data saved to Firestore")


if __name__ == "__main__":
    main()
