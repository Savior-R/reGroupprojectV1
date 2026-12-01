import { afterEach, describe, expect, it, vi } from 'vitest'
import { createLogger } from './logger'

describe('logger', () => {
  afterEach(() => {
    vi.unstubAllEnvs()
    vi.restoreAllMocks()
  })

  it('writes a structured entry with scope and event', () => {
    const sink = vi.spyOn(console, 'warn').mockImplementation(() => {})
    createLogger('classroom').warn('perception_error', { code: 'ASR_TIMEOUT' })

    expect(sink).toHaveBeenCalledTimes(1)
    const [message, entry] = sink.mock.calls[0] as [string, Record<string, unknown>]
    expect(message).toBe('[classroom] perception_error')
    expect(entry).toMatchObject({
      level: 'warn',
      scope: 'classroom',
      event: 'perception_error',
      code: 'ASR_TIMEOUT',
    })
    expect(typeof entry.ts).toBe('string')
  })

  it('redacts sensitive context keys', () => {
    const sink = vi.spyOn(console, 'warn').mockImplementation(() => {})
    createLogger('auth').warn('login_failed', {
      account_id: 'account-1',
      token: 'jwt-value',
      password: 'plain-text',
      nested: { authorization: 'Bearer jwt-value' },
    })

    const [, entry] = sink.mock.calls[0] as [string, Record<string, unknown>]
    expect(entry.account_id).toBe('account-1')
    expect(entry.token).toBe('[REDACTED]')
    expect(entry.password).toBe('[REDACTED]')
  })

  it('honours VITE_LOG_LEVEL', () => {
    vi.stubEnv('VITE_LOG_LEVEL', 'error')
    const log = vi.spyOn(console, 'log').mockImplementation(() => {})
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const error = vi.spyOn(console, 'error').mockImplementation(() => {})

    const logger = createLogger('test')
    logger.debug('debug_event')
    logger.info('info_event')
    logger.warn('warn_event')
    logger.error('error_event')

    expect(log).not.toHaveBeenCalled()
    expect(warn).not.toHaveBeenCalled()
    expect(error).toHaveBeenCalledTimes(1)
  })
})
