// /세팅으로 만드는 노래 전용 채널과, 그 안의 조작판
import fs from 'node:fs';
import path from 'node:path';
import {
  ActionRowBuilder, ButtonBuilder, ButtonStyle, ChannelType, ContainerBuilder, MessageFlags, ModalBuilder,
  PermissionFlagsBits, RESTJSONErrorCodes, SectionBuilder, SeparatorBuilder, StringSelectMenuBuilder, ThumbnailBuilder, TextDisplayBuilder, TextInputBuilder, TextInputStyle,
} from 'discord.js';
import { UserError } from './player.js';
import { searchSongs } from './search-command.js';

const CHANNEL_NAME = '노래방';
const REFRESH_MS = 4_000;
const LOOPS = { off: '반복 안 함', all: '전체 반복', one: '한 곡 반복' };
const GONE = [RESTJSONErrorCodes.UnknownChannel, RESTJSONErrorCodes.UnknownMessage, RESTJSONErrorCodes.MissingAccess];

// 노래 제목은 남이 정한 글자라서 디스코드 서식이나 링크로 해석되지 않게 한다
const plain = (text, max = 60) => (text.length > max ? `${text.slice(0, max - 1)}…` : text).replace(/[\\*_~`|<>[\]:#@-]/g, '\\$&');

const clock = (seconds) => {
  const t = Math.floor(seconds || 0);
  const h = Math.floor(t / 3600);
  const m = Math.floor(t / 60) % 60;
  const sec = String(t % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
};

/** 조작판에 적을 글을 [지금 곡, 다음 곡들, 상태 한 줄]로 나눠 만든다 */
export function render(player, voiceName, jobs) {
  const i = player.tracks.findIndex((t) => t.id === player.currentId);
  const track = player.tracks[i];
  const now = track
    ? [`-# ${player.paused ? '일시정지' : '지금 재생'}`, `### ${plain(track.title, 46)}`,
      `-# ${[track.artist && plain(track.artist, 30), clock(track.duration)].filter(Boolean).join(' · ')}`]
    : ['### 재생 중인 노래 없음', '-# 검색을 눌러 노래를 담아 보세요'];
  const after = [...player.tracks.slice(i + 1), ...(player.loop === 'off' ? [] : player.tracks.slice(0, Math.max(0, i)))];
  const next = after.slice(0, 3).map((t, n) => `\`${n + 1}\` ${plain(t.title, 30)}  \`${clock(t.duration)}\``);
  if (after.length > 3) next.push(`-# 외 ${after.length - 3}곡`);
  const waiting = jobs.filter((j) => !j.error).length;
  if (waiting) next.push(`-# ${waiting}곡 받는 중`);
  const foot = `-# ${player.tracks.length}곡 · 음량 ${player.volume}% · ${LOOPS[player.loop]} · ${voiceName ? `${plain(voiceName, 20)} 채널` : '음성 채널에 없음'}`;
  return [now.join('\n'), next.join('\n'), foot];
}

/** 자주 쓰는 것만 버튼으로 두고 나머지는 메뉴에 접는다 */
export function controls(playing = false) {
  const button = (id, label, style = ButtonStyle.Secondary) => new ButtonBuilder().setCustomId(`panel:${id}`).setLabel(label).setStyle(style);
  const more = [['loop', '반복 방식 바꾸기'], ['shuffle', '순서 섞기'], ['web', '웹 열기'], ['leave', '음성 채널에서 내보내기'], ['clear', '목록 비우기']];
  return [
    new ActionRowBuilder().addComponents(
      button('prev', '이전'), button('toggle', playing ? '정지' : '재생', ButtonStyle.Primary), button('next', '다음'), button('search', '검색', ButtonStyle.Success)),
    new ActionRowBuilder().addComponents(button('quieter', '음량 −'), button('louder', '음량 +'), button('order', '순서')),
    new ActionRowBuilder().addComponents(new StringSelectMenuBuilder().setCustomId('panel:more').setPlaceholder('더보기')
      .addOptions(more.map(([value, label]) => ({ value, label })))),
  ];
}

/** 글과 버튼을 카드 하나에 담은 메시지. 유튜브 노래는 섬네일을 곁들인다. */
function card([now, next, foot], playing, video) {
  const text = (content) => new TextDisplayBuilder().setContent(content);
  const box = new ContainerBuilder().setAccentColor(0xffd23f);
  if (video) {
    box.addSectionComponents(new SectionBuilder().addTextDisplayComponents(text(now))
      .setThumbnailAccessory(new ThumbnailBuilder().setURL(`https://i.ytimg.com/vi/${video}/mqdefault.jpg`)));
  } else box.addTextDisplayComponents(text(now));
  if (next) box.addSeparatorComponents(new SeparatorBuilder()).addTextDisplayComponents(text(next));
  box.addSeparatorComponents(new SeparatorBuilder()).addActionRowComponents(...controls(playing)).addTextDisplayComponents(text(foot));
  // content와 embeds를 비워야 예전 모양의 조작판도 이 모양으로 고쳐진다
  return { flags: MessageFlags.IsComponentsV2, components: [box], content: null, embeds: [], allowedMentions: { parse: [] } };
}

const PAGE = 25; // 디스코드 메뉴 하나에 담을 수 있는 최대 개수
const MOVES = [['next', '바로 다음에'], ['up', '위로'], ['down', '아래로'], ['top', '맨 위로'], ['bottom', '맨 아래로']];

/** 순서 바꾸기 메시지. 노래를 고르면(selected) 옮기는 버튼이 함께 나온다. */
export function orderView(player, selected = null, page = 0) {
  const { tracks, currentId } = player;
  if (!tracks.length) return { content: '목록이 비어 있습니다.', components: [] };
  const at = tracks.findIndex((t) => t.id === selected);
  const pages = Math.ceil(tracks.length / PAGE);
  // 고른 노래가 있으면 그 노래가 있는 쪽을 보여 준다
  const shownPage = at >= 0 ? Math.floor(at / PAGE) : Math.min(Math.max(0, page), pages - 1);
  const first = shownPage * PAGE;
  const part = tracks.slice(first, first + PAGE);
  const lines = part.map((t, n) => {
    const line = `\`${first + n + 1}\` ${plain(t.title, 28)}${t.id === currentId ? '  ← 지금' : ''}`;
    return t.id === selected ? `**${line}**` : line;
  });
  const head = at >= 0 ? `**${plain(tracks[at].title, 40)}** 을(를) 어디로 옮길까요?` : '옮길 노래를 고르세요';
  const menu = new StringSelectMenuBuilder().setCustomId('panel:orderPick').setPlaceholder('옮길 노래')
    .addOptions(part.map((t, n) => ({
      label: `${first + n + 1}. ${t.title}`.slice(0, 100), value: t.id, default: t.id === selected,
    })));
  const button = (id, label, disabled = false) => new ButtonBuilder().setCustomId(id).setLabel(label).setStyle(ButtonStyle.Secondary).setDisabled(disabled);
  const rows = [new ActionRowBuilder().addComponents(menu)];
  if (at >= 0) {
    rows.push(new ActionRowBuilder().addComponents(MOVES.map(([where, label]) => button(`panel:move:${where}:${selected}`, label,
      where === 'next' ? selected === currentId : (where === 'up' || where === 'top' ? at === 0 : at === tracks.length - 1)))));
  }
  if (pages > 1) {
    rows.push(new ActionRowBuilder().addComponents(
      button(`panel:orderPage:${shownPage - 1}`, '이전 쪽', shownPage === 0),
      button(`panel:orderPage:${shownPage + 1}`, '다음 쪽', shownPage === pages - 1)));
  }
  return { content: `${head}\n\n${lines.join('\n')}`, components: rows, allowedMentions: { parse: [] } };
}

export function createPanel({ bot, library, dataDir, webUrl }) {
  const file = path.join(dataDir, 'panels.json');
  const panels = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : {};
  const shown = new Map(); // guildId → 지금 조작판에 적힌 글
  const save = () => fs.writeFileSync(file, JSON.stringify(panels));

  const parts = (guildId) => render(bot.player(guildId), bot.info(guildId).channel, library.jobs(guildId));
  const content = (guildId) => parts(guildId).join('\n'); // 바뀌었는지 비교용
  const view = (guildId) => {
    const player = bot.player(guildId);
    const video = player.tracks.find((t) => t.id === player.currentId)?.video;
    return card(parts(guildId), !!player.currentId && !player.paused, video);
  };

  const actions = {
    async toggle(player, guildId, userId) {
      if (player.currentId) return player.paused ? player.resume() : player.pause();
      await bot.ensureJoined(guildId, userId);
      if (!player.tracks[0]) throw new UserError('먼저 검색 버튼으로 노래를 담아 주세요.');
      player.play(player.tracks[0].id);
    },
    next: (player) => player.skip(1),
    prev: (player) => (player.position > 3 ? player.seek(0) : player.skip(-1)),
    quieter: (player) => player.setVolume(player.volume - 5),
    louder: (player) => player.setVolume(player.volume + 5),
    shuffle: (player) => player.shuffle(),
    loop: (player) => {
      const names = Object.keys(LOOPS);
      player.setLoop(names[(names.indexOf(player.loop) + 1) % names.length]);
    },
    leave: (player) => player.leave(),
  };

  async function refresh() {
    for (const [guildId, { channelId, messageId }] of Object.entries(panels)) {
      try {
        const next = content(guildId);
        if (shown.get(guildId) === next) continue;
        const channel = await bot.channel(channelId);
        try {
          await channel.messages.edit(messageId, view(guildId));
        } catch (err) {
          if (err.code !== RESTJSONErrorCodes.InvalidFormBodyOrContentType) throw err;
          // 예전 모양의 메시지를 고칠 수 없으면 새로 올리고 옛것은 지운다
          const message = await channel.send(view(guildId));
          await channel.messages.delete(messageId).catch(() => {});
          panels[guildId] = { channelId, messageId: message.id };
          save();
        }
        shown.set(guildId, next);
      } catch (err) {
        if (GONE.includes(err.code)) { delete panels[guildId]; save(); }
        else console.warn('[조작판]', err.message);
      }
    }
  }

  return {
    refresh,
    start: () => setInterval(refresh, REFRESH_MS).unref(),

    /** /세팅: 채널이 없으면 만들고, 조작판을 새로 올린다 */
    async setup(interaction) {
      const { guild, guildId } = interaction;
      const old = panels[guildId];
      let channel = old ? await guild.channels.fetch(old.channelId).catch(() => null) : null;
      if (!channel) {
        if (!guild.members.me.permissions.has(PermissionFlagsBits.ManageChannels)) {
          throw new UserError(`봇에게 **채널 관리** 권한이 필요합니다. 아래 링크로 한 번 더 초대해 주세요.\n${bot.inviteUrl()}`);
        }
        channel = await guild.channels.create({
          name: CHANNEL_NAME,
          type: ChannelType.GuildText,
          topic: '노래 봇 조작판. 검색 버튼으로 노래를 담으세요.',
          permissionOverwrites: [{ id: guild.members.me.id, allow: [PermissionFlagsBits.ViewChannel, PermissionFlagsBits.SendMessages] }],
        });
      }
      const message = await channel.send(view(guildId));
      if (old) await channel.messages.delete(old.messageId).catch(() => {});
      panels[guildId] = { channelId: channel.id, messageId: message.id };
      shown.set(guildId, content(guildId));
      save();
      await interaction.editReply(`<#${channel.id}> 채널에 조작판을 만들었습니다.`);
    },

    /** 조작판의 버튼과 검색창 */
    async handle(interaction) {
      let action = interaction.customId.slice('panel:'.length);
      const { guildId, user } = interaction;
      // 메뉴에서 고른 것은 버튼을 누른 것과 똑같이 처리하고, 메뉴는 다시 빈 상태로 돌린다
      const fromMenu = action === 'more';
      if (fromMenu) action = interaction.values[0];
      const resetMenu = () => fromMenu && interaction.message.edit(view(guildId)).catch(() => {});
      try {
        if (action === 'search') {
          const input = new TextInputBuilder().setCustomId('query').setLabel('노래 제목, 가수 또는 유튜브 링크')
            .setStyle(TextInputStyle.Short).setMaxLength(200).setRequired(true);
          return await interaction.showModal(new ModalBuilder().setCustomId('panel:query').setTitle('노래 찾기')
            .addComponents(new ActionRowBuilder().addComponents(input)));
        }
        if (action === 'query') {
          await interaction.deferReply({ flags: MessageFlags.Ephemeral });
          return await searchSongs(library, interaction, interaction.fields.getTextInputValue('query'));
        }
        if (action === 'web') {
          await interaction.reply({ content: `${webUrl(guildId, user.id)}\n-# 나만 쓰는 링크입니다.`, flags: MessageFlags.Ephemeral });
          return await resetMenu();
        }
        if (action === 'clear') {
          const count = bot.player(guildId).tracks.length;
          if (!count) throw new UserError('지울 노래가 없습니다.');
          const confirm = new ButtonBuilder().setCustomId('panel:clearConfirm').setLabel('모두 지우기').setStyle(ButtonStyle.Danger);
          await interaction.reply({
            content: `목록의 노래 ${count}곡을 모두 지울까요? 되돌릴 수 없습니다.`,
            components: [new ActionRowBuilder().addComponents(confirm)], flags: MessageFlags.Ephemeral,
          });
          return await resetMenu();
        }
        if (action === 'clearConfirm') {
          bot.player(guildId).clear();
          await interaction.update({ content: '목록을 모두 지웠습니다.', components: [] });
          return await refresh();
        }
        if (action === 'order') {
          return await interaction.reply({ ...orderView(bot.player(guildId)), flags: MessageFlags.Ephemeral });
        }
        if (action === 'orderPick') return await interaction.update(orderView(bot.player(guildId), interaction.values[0]));
        if (action.startsWith('orderPage:')) return await interaction.update(orderView(bot.player(guildId), null, Number(action.split(':')[1])));
        if (action.startsWith('move:')) {
          const [, where, id] = action.split(':');
          const player = bot.player(guildId);
          // 그 사이에 지워진 노래면 목록만 새로 보여 준다
          if (player.tracks.some((t) => t.id === id)) player.move(id, where);
          await interaction.update(orderView(player, id));
          return await refresh();
        }
        if (!Object.hasOwn(actions, action)) return;
        await interaction.deferUpdate();
        await actions[action](bot.player(guildId), guildId, user.id);
        await interaction.editReply(view(guildId));
        shown.set(guildId, content(guildId));
      } catch (err) {
        if (!(err instanceof UserError)) console.error('[조작판 오류]', err);
        const reply = { content: err instanceof UserError ? err.message : '문제가 생겼습니다. 잠시 뒤 다시 시도해 주세요.', flags: MessageFlags.Ephemeral };
        if (action === 'query' && interaction.deferred) await interaction.editReply(reply.content).catch(() => {});
        else if (interaction.deferred || interaction.replied) await interaction.followUp(reply).catch(() => {});
        else await interaction.reply(reply).catch(() => {});
      }
    },
  };
}
