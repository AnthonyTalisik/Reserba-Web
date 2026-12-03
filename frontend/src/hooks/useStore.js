import { useEffect, useSyncExternalStore } from 'react'
import { useAuth } from '../context/AuthContext.jsx'
import { clearStore, db, refreshStore, subscribe, getVersion } from '../data/remoteStore.js'

/** Loads the signed-in user's API-backed Firestore data and subscribes the page to updates. */
export function useStore() {
  useSyncExternalStore(subscribe, getVersion)
  const { user } = useAuth()
  const userId = user?.uid
  useEffect(() => {
    if (userId) refreshStore().catch(() => {})
    else clearStore()
  }, [userId])
  return db
}
