// /세팅으로 만드는 노래 전용 채널과, 그 안의 조작판
import fs from 'node:fs';
import path from 'node:path';
import {
  ActionRowBuilder, ButtonBuilder, ButtonStyle, ChannelType, MessageFlags, ModalBuilder,
  PermissionFlagsBits, RESTJSONErrorCodes, TextInputBuilder, TextInputStyle,
} from 'discord.js';
import { UserError } from './player.js';
import { searchSongs } from './search-command.js';

const CHANNEL_NAME = '노래방';
const REFRESH_MS = 4_000;
const LOOPS = { off: '반복 안 함', all: '전체 반복', one: '한 곡 반복' };
const GONE = [RESTJSONErrorCodes.UnknownChannel, RESTJSONErrorCodes.UnknownMessage, RESTJSONErrorCodes.MissingAccess];

// 노래 제목은 남이 정한 글자라서 디스코드 서식이나 링크로 해석되지 않게 한다
const plain = (text, max = 60) => (text.length > max ? `${text.slice(0, max - 1)}…` : text).replace(/[\\*_~`|<>[\]:#@-]/g, '\\$&');

export function render(player, voiceName, jobs) {
  const i = player.tracks.findIndex((t) => t.id === player.currentId);
  const track = player.tracks[i];
  const lines = [track ? `## ${player.paused ? '⏸️' : '🎵'} ${plain(track.title)}` : '## 재생 중인 노래 없음'];
  if (track?.artist) lines.push(plain(track.artist));
  const next = [...player.tracks.slice(i + 1), ...(player.loop === 'off' ? [] : player.tracks.slice(0, Math.max(0, i)))].slice(0, 5);
  if (next.length) lines.push('', '**다음**', ...next.map((t, n) => `${n + 1}. ${plain(t.title)}`));
  const waiting = jobs.filter((j) => !j.error).length;
  if (waiting) lines.push('', `⏳ ${waiting}곡 받는 중`);
  lines.push('', `-# ${player.tracks.length}곡 · 음량 ${player.volume}% · ${LOOPS[player.loop]} · ${voiceName ? `${plain(voiceName)} 채널` : '음성 채널에 없음'}`);
  return lines.join('\n');
}

export function buttons() {
  const button = (id, label, style = ButtonStyle.Secondary) => new ButtonBuilder().setCustomId(`panel:${id}`).setLabel(label).setStyle(style);
  return [
    new ActionRowBuilder().addComponents(
      button('prev', '⏮️'), button('toggle', '⏯️', ButtonStyle.Primary), button('next', '⏭️'), button('quieter', '🔉'), button('louder', '🔊')),
    new ActionRowBuilder().addComponents(
      button('search', '🔍 검색', ButtonStyle.Success), button('shuffle', '섞기'), button('loop', '반복'), button('web', '웹 열기'), button('leave', '나가기', ButtonStyle.Danger)),
    new ActionRowBuilder().addComponents(button('clear', '🗑️ 전체 삭제', ButtonStyle.Danger)),
  ];
}

export function createPanel({ bot, library, dataDir, webUrl }) {
  const file = path.join(dataDir, 'panels.json');
  const panels = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : {};
  const shown = new Map(); // guildId → 지금 조작판에 적힌 글
  const save = () => fs.writeFileSync(file, JSON.stringify(panels));

  const content = (guildId) => render(bot.player(guildId), bot.info(guildId).channel, library.jobs(guildId));
  const view = (guildId) => ({ content: content(guildId), components: buttons(), allowedMentions: { parse: [] } });

  const actions = {
    async toggle(player, guildId, userId) {
      if (player.currentId) return player.paused ? player.resume() : player.pause();
      await bot.ensureJoined(guildId, userId);
      if (!player.tracks[0]) throw new UserError('먼저 🔍 검색으로 노래를 담아 주세요.');
      player.play(player.tracks[0].id);
    },
    next: (player) => player.skip(1),
    prev: (player) => (player.position > 3 ? player.seek(0) : player.skip(-1)),
    quieter: (player) => player.setVolume(player.volume - 10),
    louder: (player) => player.setVolume(player.volume + 10),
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
        await channel.messages.edit(messageId, view(guildId));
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
      const action = interaction.customId.slice('panel:'.length);
      const { guildId, user } = interaction;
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
          return await interaction.reply({ content: `${webUrl(guildId, user.id)}\n-# 나만 쓰는 링크입니다.`, flags: MessageFlags.Ephemeral });
        }
        if (action === 'clear') {
          const count = bot.player(guildId).tracks.length;
          if (!count) throw new UserError('지울 노래가 없습니다.');
          const confirm = new ButtonBuilder().setCustomId('panel:clearConfirm').setLabel('모두 지우기').setStyle(ButtonStyle.Danger);
          return await interaction.reply({
            content: `목록의 노래 ${count}곡을 모두 지울까요? 되돌릴 수 없습니다.`,
            components: [new ActionRowBuilder().addComponents(confirm)], flags: MessageFlags.Ephemeral,
          });
        }
        if (action === 'clearConfirm') {
          bot.player(guildId).clear();
          await interaction.update({ content: '목록을 모두 지웠습니다.', components: [] });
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
