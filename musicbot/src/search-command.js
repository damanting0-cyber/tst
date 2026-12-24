// 디스코드의 /검색 명령과 결과 고르기
import { ActionRowBuilder, MessageFlags, StringSelectMenuBuilder } from 'discord.js';
import { UserError } from './player.js';
import { videoId } from './youtube.js';

export const PICK_ID = 'pick-youtube';

const cut = (text, max) => (text.length > max ? `${text.slice(0, max - 1)}…` : text);
const clock = (s) => (s ? `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}` : '');
const who = (interaction) => ({ guildId: interaction.guildId, userId: interaction.user.id });

/** 링크를 받고, 다 받으면 같은 메시지에 결과를 알려 준다 */
async function add(library, interaction, links) {
  const jobs = links.map((link) => library.addYoutube(who(interaction), link));
  await interaction.editReply({ content: `${links.length}곡을 받는 중입니다. 잠시 걸릴 수 있습니다.`, components: [] });
  const done = await Promise.all(jobs);
  const text = done.map((job) => (job.error ? `실패: ${cut(job.title, 80)} (${job.error})` : `담았습니다: ${cut(job.title, 80)}`)).join('\n');
  // 메시지를 고칠 수 있는 시간(15분)이 지났으면 그냥 넘어간다
  await interaction.editReply(cut(text, 2000)).catch(() => {});
}

/** 검색어면 고를 목록을 보여 주고, 링크면 바로 담는다 */
export const searchCommand = (library, interaction) => searchSongs(library, interaction, interaction.options.getString('검색어', true));

export async function searchSongs(library, interaction, text) {
  const query = text.trim();
  if (videoId(query)) return add(library, interaction, [query]);
  const results = await library.search(interaction.guildId, query);
  if (!results.length) return interaction.editReply('검색 결과가 없습니다.');
  const menu = new StringSelectMenuBuilder()
    .setCustomId(PICK_ID)
    .setPlaceholder('담을 노래를 고르세요 (여러 개 가능)')
    .setMaxValues(results.length)
    .addOptions(results.map((v) => ({
      label: cut(v.title, 100),
      value: v.id,
      description: cut([v.channel, clock(v.duration)].filter(Boolean).join(' · ') || '유튜브', 100),
    })));
  return interaction.editReply({ content: `"${cut(query, 100)}" 검색 결과`, components: [new ActionRowBuilder().addComponents(menu)] });
}

export async function pickSong(library, interaction) {
  try {
    await interaction.deferUpdate({ flags: MessageFlags.Ephemeral });
    await add(library, interaction, interaction.values.map((id) => `https://youtu.be/${id}`));
  } catch (err) {
    if (!(err instanceof UserError)) console.error('[검색 선택 오류]', err);
    const content = err instanceof UserError ? err.message : '문제가 생겼습니다. 잠시 뒤 다시 시도해 주세요.';
    await interaction.editReply({ content, components: [] }).catch(() => {});
  }
}
