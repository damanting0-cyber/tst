import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  ActionRowBuilder, ApplicationCommandOptionType, ButtonBuilder, ButtonStyle, ChannelType, Client, Events,
  GatewayIntentBits, InteractionContextType, MessageFlags, PermissionFlagsBits, RESTJSONErrorCodes,
} from 'discord.js';
import { watchUpdates } from './auto-update.js';
import { createLibrary } from './library.js';
import { createPanel } from './panel.js';
import { GuildPlayer, UserError } from './player.js';
import { PICK_ID, pickSong, searchCommand } from './search-command.js';
import { Tokens } from './token.js';
import { createWeb } from './web.js';

const {
  DISCORD_TOKEN, PORT = '8080', MAX_FILE_MB = '100', MAX_GUILD_MB = '2000',
} = process.env;
const PUBLIC_URL = (process.env.PUBLIC_URL || `http://localhost:${PORT}`).replace(/\/+$/, '');
const DATA_DIR = process.env.DATA_DIR || path.join(path.dirname(fileURLToPath(import.meta.url)), '../data');
// 채널 보기, 메시지 보내기, 메시지 기록 보기, 채널 관리, 음성 연결, 말하기
const INVITE_PERMISSIONS = 3214352;
const EMPTY_LEAVE_MS = 3 * 60_000;
const MEMBER_CACHE_MS = 5 * 60_000;

if (!DISCORD_TOKEN) {
  console.error('DISCORD_TOKEN이 없습니다. .env.example을 .env로 복사해 토큰을 넣어 주세요.');
  process.exit(1);
}
if (['ffmpeg', 'ffprobe'].some((cmd) => spawnSync(cmd, ['-version']).error)) {
  console.error('ffmpeg가 설치되어 있지 않습니다. 설치한 뒤 다시 실행해 주세요.');
  process.exit(1);
}

const client = new Client({ intents: [GatewayIntentBits.Guilds, GatewayIntentBits.GuildVoiceStates] });
const tokens = new Tokens(DATA_DIR);
const players = new Map();
const memberChecks = new Map();
const emptyTimers = new Map();

const listeners = (channel) => channel.members.filter((m) => !m.user.bot).size;

const bot = {
  player(guildId) {
    if (!players.has(guildId)) players.set(guildId, new GuildPlayer(guildId, DATA_DIR, { behaviors: { maxMissedFrames: 250 } }));
    return players.get(guildId);
  },

  /** 링크를 받은 뒤 서버에서 나간 사람은 막는다 */
  async isMember(guildId, userId) {
    const guild = client.guilds.cache.get(guildId);
    if (!guild) return false;
    const key = `${guildId}:${userId}`;
    const cached = memberChecks.get(key);
    if (cached && cached.until > Date.now()) return cached.ok;
    let ok = true;
    try {
      await guild.members.fetch({ user: userId, force: true });
    } catch (err) {
      if (err.code !== RESTJSONErrorCodes.UnknownMember) throw err;
      ok = false;
    }
    memberChecks.set(key, { ok, until: Date.now() + MEMBER_CACHE_MS });
    return ok;
  },

  info(guildId) {
    const guild = client.guilds.cache.get(guildId);
    const channel = guild?.channels.cache.get(bot.player(guildId).channelId);
    return { guild: guild?.name ?? null, channel: channel?.name ?? null };
  },

  channel: (id) => client.channels.fetch(id),

  inviteUrl: () => `https://discord.com/oauth2/authorize?client_id=${client.application.id}&scope=bot%20applications.commands&permissions=${INVITE_PERMISSIONS}`,

  async ensureJoined(guildId, userId, { follow = false } = {}) {
    const player = bot.player(guildId);
    const guild = client.guilds.cache.get(guildId);
    const now = guild.channels.cache.get(player.channelId);
    const target = guild.voiceStates.cache.get(userId)?.channel;
    if (now && (!follow || !target || target.id === now.id)) return now;
    // 다른 채널에서 누가 듣고 있으면 뺏어 가지 않는다
    if (now && listeners(now) > 0) throw new UserError(`지금 ${now.name} 채널에서 재생 중입니다.`, 409);
    if (!target) throw new UserError('먼저 음성 채널에 들어가 주세요.', 409);
    if (target.type !== ChannelType.GuildVoice) throw new UserError('일반 음성 채널에서만 재생할 수 있습니다.', 409);
    if (!target.joinable || !target.speakable) {
      throw new UserError(`${target.name} 채널에 들어갈 수 없습니다. 봇의 연결·말하기 권한과 인원 제한을 확인해 주세요.`, 403);
    }
    await player.join(target);
    return target;
  },
};

const library = createLibrary({ bot, maxFileMb: Number(MAX_FILE_MB), maxGuildMb: Number(MAX_GUILD_MB) });

const webUrl = (guildId, userId) => {
  // 방금 명령을 쓴 사람은 멤버가 확실하므로, 웹을 처음 열 때 디스코드에 다시 묻지 않는다
  memberChecks.set(`${guildId}:${userId}`, { ok: true, until: Date.now() + MEMBER_CACHE_MS });
  return `${PUBLIC_URL}/#${tokens.create(guildId, userId)}`;
};
const panel = createPanel({ bot, library, dataDir: DATA_DIR, webUrl });

const commands = {
  세팅: {
    description: '노래 전용 채널과 조작판을 만듭니다',
    permissions: PermissionFlagsBits.ManageChannels,
    run: (interaction) => panel.setup(interaction),
  },
  검색: {
    description: '유튜브에서 노래를 찾아 목록에 담습니다',
    options: [{ type: ApplicationCommandOptionType.String, name: '검색어', description: '노래 제목, 가수 또는 유튜브 링크', required: true, max_length: 200 }],
    run: (interaction) => searchCommand(library, interaction),
  },
  노래: {
    description: '봇을 음성 채널로 부르고, 노래를 올릴 웹 링크를 받습니다',
    async run(interaction) {
      const { guildId, user } = interaction;
      let text;
      try {
        const channel = await bot.ensureJoined(guildId, user.id, { follow: true });
        text = `**${channel.name}** 채널에 있습니다. 아래에서 노래를 올려 주세요.`;
      } catch (err) {
        if (!(err instanceof UserError)) throw err;
        text = `${err.message}\n노래 목록은 아래에서 볼 수 있습니다.`;
      }
      const url = webUrl(guildId, user.id);
      const note = '-# 나만 쓰는 링크입니다. 7일 동안 쓸 수 있습니다.';
      // 디스코드 버튼은 localhost 주소를 거절할 수 있어, 그때는 본문에 링크를 쓴다
      if (new URL(url).hostname === 'localhost') return interaction.editReply(`${text}\n${url}\n${note}`);
      const button = new ButtonBuilder().setStyle(ButtonStyle.Link).setLabel('노래 올리기').setURL(url);
      await interaction.editReply({ content: `${text}\n${note}`, components: [new ActionRowBuilder().addComponents(button)] });
    },
  },
  다음: {
    description: '다음 노래로 넘깁니다',
    async run(interaction) {
      const player = bot.player(interaction.guildId);
      if (!player.currentId) throw new UserError('재생 중인 노래가 없습니다.');
      player.skip(1);
      const track = player.tracks.find((t) => t.id === player.currentId);
      await interaction.editReply(track ? `다음 노래: ${track.title}` : '마지막 노래였습니다. 재생을 마쳤습니다.');
    },
  },
  나가기: {
    description: '재생을 멈추고 봇을 내보냅니다',
    async run(interaction) {
      bot.player(interaction.guildId).leave();
      await interaction.editReply('음성 채널에서 나왔습니다.');
    },
  },
};

client.on(Events.InteractionCreate, async (interaction) => {
  if (interaction.isStringSelectMenu() && interaction.customId === PICK_ID) return pickSong(library, interaction);
  if ((interaction.isButton() || interaction.isModalSubmit() || interaction.isStringSelectMenu()) && interaction.customId.startsWith('panel:')) return panel.handle(interaction);
  if (!interaction.isChatInputCommand() || !Object.hasOwn(commands, interaction.commandName)) return;
  try {
    await interaction.deferReply({ flags: MessageFlags.Ephemeral });
    await commands[interaction.commandName].run(interaction);
  } catch (err) {
    if (!(err instanceof UserError)) console.error('[명령 오류]', err);
    const text = err instanceof UserError ? err.message : '문제가 생겼습니다. 잠시 뒤 다시 시도해 주세요.';
    if (interaction.deferred) await interaction.editReply(text).catch(() => {});
  }
});

// 채널에 사람이 없으면 잠시 기다렸다가 나간다
client.on(Events.VoiceStateUpdate, (_old, { guild }) => {
  const channel = guild.channels.cache.get(players.get(guild.id)?.channelId);
  if (channel && listeners(channel) === 0) {
    if (!emptyTimers.has(guild.id)) {
      emptyTimers.set(guild.id, setTimeout(() => {
        emptyTimers.delete(guild.id);
        bot.player(guild.id).leave();
      }, EMPTY_LEAVE_MS));
    }
  } else {
    clearTimeout(emptyTimers.get(guild.id));
    emptyTimers.delete(guild.id);
  }
});

client.on(Events.Error, (err) => console.error('[디스코드 오류]', err));

client.once(Events.ClientReady, async (ready) => {
  console.log(`${ready.user.tag} 로그인 완료`);
  console.log(`초대 링크: ${bot.inviteUrl()}`);
  panel.start();
  await ready.application.commands.set(Object.entries(commands).map(([name, { description, options, permissions }]) => ({
    name, description, options, defaultMemberPermissions: permissions, contexts: [InteractionContextType.Guild],
  })));
});

const server = createWeb({
  bot, tokens, library, maxFileMb: Number(MAX_FILE_MB), maxGuildMb: Number(MAX_GUILD_MB),
}).listen(Number(PORT), (err) => {
  if (err) throw err;
  console.log(`웹 주소: ${PUBLIC_URL}`);
});

async function shutdown(code) {
  for (const player of players.values()) player.leave();
  server.close();
  await client.destroy();
  process.exit(code);
}
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => shutdown(0));

// 폰(start.sh)에서만 켜 둔 채 업데이트한다. 75로 끝나면 start.sh가 다시 켠다.
if (process.env.MUSICBOT_AUTO) {
  watchUpdates({
    dir: fileURLToPath(new URL('..', import.meta.url)),
    isIdle: () => [...players].every(([guildId, p]) => !p.currentId && library.jobs(guildId).every((j) => j.error)),
    restart: () => shutdown(75),
  });
}

await client.login(DISCORD_TOKEN);
