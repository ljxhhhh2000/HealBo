import { createHash } from 'node:crypto';

export const EMBEDDING_DIMENSION = 1536;
const MAX_INPUT_LENGTH = 32_768;
const CONTEXT_MARKER = '\n\nAnswer using the following information:\n';
const EMERGENCY_PATTERN = /胸痛|呼吸困难|无法呼吸|昏迷|中风|卒中|大出血|严重出血|自杀|窒息|心脏骤停/;

function hash(value) {
  return createHash('sha256').update(value).digest();
}

function tokenize(text) {
  const normalized = text.normalize('NFKC').toLowerCase()
    .replace(/\[(?:手机号|身份证号)已隐藏\]/gu, ' ')
    .replace(/(?:我的)?手机号是|身份证号是/gu, ' ');
  const tokens = normalized.match(/[\p{Script=Han}]|[a-z0-9]+/gu) ?? [];
  const features = [];
  for (let index = 0; index < tokens.length; index += 1) {
    const token = tokens[index];
    features.push(token);
    if (/\p{Script=Han}/u.test(token) && index + 1 < tokens.length) {
      features.push(token + tokens[index + 1]);
    }
  }
  return features.length > 0 ? features : ['empty-input'];
}

export function createEmbedding(input) {
  if (typeof input !== 'string' || input.length > MAX_INPUT_LENGTH) {
    throw new TypeError('Embedding input must be a string of at most 32768 characters');
  }
  const vector = new Array(EMBEDDING_DIMENSION).fill(0);
  for (const feature of tokenize(input)) {
    const digest = hash(feature);
    const index = digest.readUInt32BE(0) % EMBEDDING_DIMENSION;
    const sign = (digest[4] & 1) === 0 ? 1 : -1;
    vector[index] += sign;
  }
  const magnitude = Math.sqrt(vector.reduce((sum, value) => sum + value * value, 0));
  if (!Number.isFinite(magnitude) || magnitude === 0) {
    // Hash collisions can cancel every feature. Always return a deterministic
    // unit vector rather than NaN/null, including for token-free input.
    vector[0] = 1;
    return vector;
  }
  return vector.map((value) => value / magnitude);
}

function messageText(message) {
  if (typeof message.content === 'string') {
    return message.content;
  }
  if (Array.isArray(message.content)) {
    return message.content
      .filter((part) => part?.type === 'text' && typeof part.text === 'string')
      .map((part) => part.text)
      .join('\n');
  }
  return '';
}

function latestUserText(messages) {
  return messageText([...messages].reverse().find((message) => message.role === 'user') ?? {});
}

function retrievedContexts(userText) {
  const markerIndex = userText.lastIndexOf(CONTEXT_MARKER);
  if (markerIndex < 0) {
    return [];
  }
  // The injector does not expose source boundaries in the message text. Treat
  // the whole retrieved block as one source so paragraph breaks cannot invent
  // citation ordinals that exceed the API's returned source list.
  const context = userText.slice(markerIndex + CONTEXT_MARKER.length).trim();
  return context ? [context] : [];
}

function safeGroundedAnswer(contexts) {
  if (contexts.length === 0) {
    return '没有找到可靠资料，无法回答该问题。请咨询医院官方渠道或线下医务人员。';
  }
  const citations = contexts.map((_, index) => `[${index + 1}]`).join('');
  return `根据已审核检索资料，建议以医院官方就诊安排和现场医务人员的说明为准。`
    + `本模拟回答不提供诊断、处方或个体化检查建议。${citations}`;
}

function isTriageRequest(request) {
  const systemText = request.messages
    .filter((message) => message.role === 'system')
    .map(messageText)
    .join('\n');
  const responseType = request.response_format?.type;
  return (systemText.includes('分诊') && systemText.includes('JSON'))
    || responseType === 'json_object'
    || responseType === 'json_schema';
}

function structuredTriage(request) {
  const userText = messageText(request.messages.findLast((message) => message.role === 'user') ?? {});
  const emergency = EMERGENCY_PATTERN.test(userText);
  const departmentsFrom = userText.lastIndexOf('可用科室：');
  const symptomsFrom = userText.lastIndexOf('症状：', departmentsFrom);
  const symptoms = userText.slice(symptomsFrom + '症状：'.length, departmentsFrom);
  const departments = [...userText.slice(departmentsFrom + '可用科室：'.length).matchAll(/(?:^|\n)(?:-\s*)?(\d+):([^\r\n]+)/g)];
  const requested = !emergency && departmentsFrom > symptomsFrom && symptomsFrom !== -1
    ? departments.find(([, , name]) => symptoms.includes(name.trim()))
    : undefined;
  return {
    departmentIds: requested ? [Number(requested[1])] : [],
    urgency: emergency ? 'EMERGENCY' : 'ROUTINE',
    reasons: [],
    missingInformation: [],
    confidence: emergency ? 1 : requested ? 0.9 : 0.3,
    requiresEmergencyCare: emergency
  };
}

function approximateTokens(text) {
  return Math.max(1, Math.ceil(Buffer.byteLength(text, 'utf8') / 4));
}

export function createChatCompletion(request) {
  if (!request || !Array.isArray(request.messages) || request.messages.length === 0) {
    throw new TypeError('messages must be a non-empty array');
  }
  const prompt = request.messages.map(messageText).join('\n');
  const userText = latestUserText(request.messages);
  const generalHelp = request.messages.some((message) => message.role === 'system'
    && messageText(message).includes('仅回答通用就医知识与一般性健康科普'));
  const content = isTriageRequest(request)
    ? JSON.stringify(structuredTriage(request))
    : generalHelp
      ? (/预约|挂号/.test(userText) ? '预约挂号是提前选择就诊科室和时间段。' : '这是通用就医知识的模拟回复。')
      : safeGroundedAnswer(retrievedContexts(userText));
  const model = typeof request.model === 'string' && request.model ? request.model : 'mock-chat';
  const promptTokens = approximateTokens(prompt);
  const completionTokens = approximateTokens(content);
  return {
    id: `chatcmpl-mock-${hash(prompt + content).toString('hex').slice(0, 24)}`,
    object: 'chat.completion',
    created: 1_700_000_000,
    model,
    choices: [{
      index: 0,
      message: { role: 'assistant', content },
      finish_reason: 'stop'
    }],
    usage: {
      prompt_tokens: promptTokens,
      completion_tokens: completionTokens,
      total_tokens: promptTokens + completionTokens
    }
  };
}

export function createEmbeddingResponse(request) {
  if (!request || typeof request.model !== 'string' || !request.model) {
    throw new TypeError('model is required');
  }
  const inputs = typeof request.input === 'string' ? [request.input] : request.input;
  if (!Array.isArray(inputs) || inputs.length === 0 || inputs.length > 128) {
    throw new TypeError('input must be a string or a non-empty array of at most 128 strings');
  }
  const promptTokens = inputs.reduce((sum, input) => sum + approximateTokens(input), 0);
  return {
    object: 'list',
    model: request.model,
    data: inputs.map((input, index) => ({
      object: 'embedding',
      index,
      embedding: createEmbedding(input)
    })),
    usage: { prompt_tokens: promptTokens, total_tokens: promptTokens }
  };
}
