import { createContext, useContext, useEffect, useRef, useState } from 'react'
import {
  createUserWithEmailAndPassword,
  deleteUser,
  onAuthStateChanged,
  signInWithEmailAndPassword,
  signOut,
} from 'firebase/auth'
import { auth } from '../firebase.js'
import { api, apiErrorMessage } from '../api/client.js'
import { clearStore } from '../data/remoteStore.js'

const AuthContext = createContext(null)

// eslint-disable-next-line react-refresh/only-export-components
export const useAuth = () => useContext(AuthContext)

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null)
  const [loading, setLoading] = useState(true)
  const registeringRef = useRef(false)

  useEffect(() => onAuthStateChanged(auth, async (firebaseUser) => {
    if (!firebaseUser) {
      setUser(null)
      clearStore()
      setLoading(false)
      return
    }
    if (registeringRef.current) {
      setUser(null)
      setLoading(false)
      return
    }
    try {
      const { data } = await api.get('/auth/me')
      setUser(data)
    } catch {
      setUser(null)
      await signOut(auth).catch(() => {})
    } finally {
      setLoading(false)
    }
  }), [])

  async function login(email, password) {
    try {
      await signInWithEmailAndPassword(auth, email.trim(), password)
      const { data } = await api.get('/auth/me')
      setUser(data)
      return { user: data, error: null }
    } catch (error) {
      await signOut(auth).catch(() => {})
      setUser(null)
      return { user: null, error: apiErrorMessage(error) }
    }
  }

  async function registerAccount(profile) {
    let credential
    registeringRef.current = true
    try {
      credential = await createUserWithEmailAndPassword(auth, profile.email.trim(), profile.password)
      const publicProfile = {
        firstName: profile.firstName,
        middleName: profile.middleName,
        lastName: profile.lastName,
        idNumber: profile.idNumber,
        organization: profile.organization,
        role: profile.role,
      }
      await api.post('/auth/register', publicProfile)
      await signOut(auth)
      setUser(null)
      return { error: null }
    } catch (error) {
      if (credential?.user) await deleteUser(credential.user).catch(() => {})
      setUser(null)
      return { error: apiErrorMessage(error) }
    } finally {
      registeringRef.current = false
    }
  }

  async function updateProfile(phoneNumber) {
    try {
      const { data } = await api.patch('/auth/me', { phoneNumber })
      setUser(data)
      return { user: data, error: null }
    } catch (error) {
      return { user: null, error: apiErrorMessage(error) }
    }
  }

  async function logout() {
    await signOut(auth)
    setUser(null)
  }

  return <AuthContext.Provider value={{ user, loading, login, registerAccount, updateProfile, logout }}>{children}</AuthContext.Provider>
}
